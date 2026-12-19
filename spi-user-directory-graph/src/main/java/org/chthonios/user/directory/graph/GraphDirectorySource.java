package org.chthonios.user.directory.graph;

import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.core.sdk.HttpAdapter;
import org.chthonios.core.sdk.Iam;
import org.chthonios.user.spi.DirectoryScan;
import org.chthonios.user.spi.DirectorySource;
import org.chthonios.user.spi.PrincipalKind;
import org.chthonios.user.spi.SourceGroup;
import org.chthonios.user.spi.SourcePrincipal;
import org.chthonios.user.spi.SourceUnavailableException;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads the cloud-only and guest accounts of one Microsoft Entra tenant, and its cloud groups. It is meant to follow
 * an {@code ldap} source: accounts and groups synchronised from Active Directory are left to that source.
 *
 * <p>A person's subject is the one IAM gave them when they signed in through the configured provider, so an account
 * that has never signed in is not listed. Their anchor is the Entra object ID. Nothing is derived from an email
 * address or a user principal name.</p>
 *
 * <p>Any refusal, failure or reply that is not complete and well formed fails the scan, so a short answer is never
 * taken for a tenant that shrank. Messages never hold what was sent or what came back, and nothing is logged.</p>
 *
 * @since 1.0.0
 */
final class GraphDirectorySource implements DirectorySource {
    static final Pattern GUID =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private static final String SCOPES = "iam:identities iam:directory";
    /** The most objects Graph returns in one page. */
    private static final String PAGE = "999";
    /** Fewer users, whose entries are far larger, so that a page stays well within an adapter's default 1 MiB. */
    private static final String USER_PAGE = "500";
    /** Far more pages than a tenant has, so that a server that never ends its list cannot hold the scan. */
    private static final int MAX_PAGES = 2000;
    /** Groups whose members are asked for in one exchange. The adapter bounds how many run at once. */
    private static final int BATCH = 20;

    private static final Map<String, String> USERS = Map.of(
            "$select", "id,displayName,mail,jobTitle,department,companyName,officeLocation,businessPhones,"
                    + "mobilePhone,accountEnabled,onPremisesSyncEnabled",
            "$expand", "manager($select=id)", "$top", USER_PAGE);
    private static final Map<String, String> GROUPS = Map.of(
            "$select", "id,displayName,mail,onPremisesSyncEnabled,visibility", "$top", PAGE);
    /** Graph filters members by type only as an advanced query, which needs the count and {@link #ADVANCED}. */
    private static final Map<String, String> MEMBERS = Map.of("$select", "id", "$count", "true", "$top", PAGE);
    private static final String MEMBER_PATH = "/transitiveMembers/microsoft.graph.user";
    private static final Map<String, String> PLAIN = Map.of("Accept", "application/json");
    /** Not for users, because an advanced query cannot expand their manager. */
    private static final Map<String, String> ADVANCED =
            Map.of("Accept", "application/json", "ConsistencyLevel", "eventual");

    private final String name;
    private final Iam iam;
    private final Map<String, String> grant;
    private final String basic;
    private final String provider;
    private final String tenant;
    private final HttpAdapter graph;

    /**
     * @param basic    the IAM client's {@code Basic} credentials
     * @param provider the IAM provider people sign in to the tenant through
     * @param tenant   the Entra tenant's GUID
     */
    GraphDirectorySource(String name, Iam iam, String audience, String basic, String provider, String tenant,
                         HttpAdapter graph) {
        this.name = name;
        this.iam = iam;
        this.grant = Map.of("grant_type", "client_credentials", "resource", audience, "scope", SCOPES);
        this.basic = basic;
        this.provider = provider;
        this.tenant = tenant;
        this.graph = graph;
    }

    @Override public String name() { return name; }

    @Override public DirectoryScan scan(String realm) throws SourceUnavailableException {
        var linked = linked(realm);
        // Enabled accounts of every origin, because a cloud group or manager can name a synchronised person.
        var subjects = new HashMap<String, String>();
        var cloud = new LinkedHashMap<String, JsonNode>();
        for (var user : list("/users", USERS)) {
            var oid = id(user);
            var subject = linked.get(oid);
            if (!flag(user, "accountEnabled", false) || subject == null) continue;
            subjects.put(oid, subject);
            if (!flag(user, "onPremisesSyncEnabled", true)) cloud.put(oid, user);
        }
        var principals = new ArrayList<SourcePrincipal>();
        for (var entry : cloud.entrySet()) {
            principals.add(principal(subjects.get(entry.getKey()), entry.getKey(), entry.getValue(), subjects));
        }
        return new DirectoryScan(principals, groups(subjects));
    }

    /** Each Entra object ID that IAM linked through the provider, with its subject. */
    private Map<String, String> linked(String realm) throws SourceUnavailableException {
        var token = iam(realm, "token", basic, grant);
        var access = text(token, "access_token");
        if (!"Bearer".equalsIgnoreCase(text(token, "token_type")) || access == null) {
            throw new SourceUnavailableException("IAM gave no usable token for identities");
        }
        var identities = iam(realm, "identities", Iam.bearer(access), Map.of("provider", provider));
        if (!identities.isArray()) throw new SourceUnavailableException("IAM's identities reply is not a list");
        var linked = new HashMap<String, String>();
        var ambiguous = new HashSet<String>();
        for (var identity : identities) {
            var subject = text(identity, "subject");
            var oid = text(identity, "oid");
            if (subject == null || oid == null || !GUID.matcher(oid).matches()) {
                throw new SourceUnavailableException("IAM's identities reply holds an invalid entry");
            }
            // Object IDs of another tenant match nobody here, which would read as everyone having left.
            if (!tenant.equalsIgnoreCase(text(identity, "tenant"))) {
                throw new SourceUnavailableException("The IAM provider signs in to another Entra tenant");
            }
            var known = linked.put(oid.toLowerCase(Locale.ROOT), subject);
            if (known != null && !known.equals(subject)) ambiguous.add(oid.toLowerCase(Locale.ROOT));
        }
        // One account with two subjects leaves no telling which is current, so neither is offered.
        linked.keySet().removeAll(ambiguous);
        return linked;
    }

    private static SourcePrincipal principal(String subject, String oid, JsonNode user, Map<String, String> subjects)
            throws SourceUnavailableException {
        var phones = user.get("businessPhones");
        var phone = phones == null || !phones.isArray() || phones.isEmpty() || !phones.get(0).isString()
                || phones.get(0).stringValue().isBlank() ? null : phones.get(0).stringValue();
        var manager = user.get("manager");
        return new SourcePrincipal(subject, oid, PrincipalKind.PERSON, text(user, "displayName"), text(user, "mail"),
                text(user, "jobTitle"), text(user, "department"), null, text(user, "companyName"),
                text(user, "officeLocation"), phone, text(user, "mobilePhone"),
                manager == null || manager.isNull() ? null : subjects.get(id(manager)));
    }

    /**
     * The tenant's cloud groups by display name, with the people of {@code subjects} among their transitive members.
     * Display names are not unique in Entra, and people can often create groups, so a name that several groups share
     * names none of them. Graph does not promise the whole membership of a group that hides it, so such a group is
     * left out too.
     */
    private List<SourceGroup> groups(Map<String, String> subjects) throws SourceUnavailableException {
        var named = new HashMap<String, Integer>();
        var cloud = new LinkedHashMap<String, JsonNode>();
        for (var group : list("/groups", GROUPS)) {
            var label = text(group, "displayName");
            if (label == null) continue;
            named.merge(label.toLowerCase(Locale.ROOT), 1, Integer::sum);
            if (!flag(group, "onPremisesSyncEnabled", true)
                    && !"HiddenMembership".equalsIgnoreCase(text(group, "visibility"))) {
                cloud.put(id(group), group);
            }
        }
        cloud.values().removeIf(group -> named.get(text(group, "displayName").toLowerCase(Locale.ROOT)) > 1);
        var groups = new ArrayList<SourceGroup>();
        var ids = List.copyOf(cloud.keySet());
        for (int from = 0; from < ids.size(); from += BATCH) {
            var batch = ids.subList(from, Math.min(ids.size(), from + BATCH));
            var first = members(batch);
            for (int i = 0; i < batch.size(); i++) {
                var members = new HashSet<String>();
                for (var member : pages(path(batch.get(i)), MEMBERS, first.get(i))) {
                    var subject = subjects.get(id(member));
                    if (subject != null) members.add(subject);
                }
                var group = cloud.get(batch.get(i));
                groups.add(new SourceGroup(text(group, "displayName"), text(group, "mail"), members));
            }
        }
        return groups;
    }

    private static String path(String group) {
        return "/groups/" + group + MEMBER_PATH;
    }

    /** The first page of each group's members, in order. */
    private List<JsonNode> members(List<String> groups) throws SourceUnavailableException {
        List<HttpResponseContext> replies;
        try {
            replies = graph.parallelRequest(groups.stream().map(group -> request(path(group), MEMBERS)).toList())
                    .getBody();
        } catch (InterruptedException interrupted) {
            throw interrupted();
        } catch (Exception failed) {
            throw new SourceUnavailableException("Microsoft Graph could not be reached");
        }
        var pages = new ArrayList<JsonNode>();
        for (var reply : replies) pages.add(page(reply));
        return pages;
    }

    private List<JsonNode> list(String path, Map<String, String> query) throws SourceUnavailableException {
        return pages(path, query, get(path, query));
    }

    /** Every object of a list, from its first page to its last, once each. */
    private List<JsonNode> pages(String path, Map<String, String> query, JsonNode first)
            throws SourceUnavailableException {
        // The tenant can change between pages, which can repeat an object.
        var objects = new LinkedHashMap<String, JsonNode>();
        Set<Map<String, String>> asked = new HashSet<>(Set.of(query));
        var page = first;
        while (true) {
            for (var object : page.get("value")) objects.putIfAbsent(id(object), object);
            var link = page.get("@odata.nextLink");
            if (link == null) return List.copyOf(objects.values());
            var next = next(path, link);
            if (!asked.add(next) || asked.size() > MAX_PAGES) {
                throw new SourceUnavailableException("Microsoft Graph's pages do not end");
            }
            page = get(path, next);
        }
    }

    /**
     * The query of a next link. Only the query is used, and only when the link continues the same list, because the
     * adapter decides where requests go.
     */
    private static Map<String, String> next(String path, JsonNode link) throws SourceUnavailableException {
        try {
            var uri = new URI(link.isString() ? link.stringValue() : "");
            if (uri.getRawPath() != null && uri.getRawPath().endsWith(path) && uri.getRawQuery() != null) {
                var query = new HashMap<String, String>();
                for (var pair : uri.getRawQuery().split("&")) {
                    int equals = pair.indexOf('=');
                    if (equals < 1 || query.put(decode(pair.substring(0, equals)), decode(pair.substring(equals + 1)))
                            != null) {
                        throw new IllegalArgumentException();
                    }
                }
                return query;
            }
        } catch (URISyntaxException | IllegalArgumentException invalid) {
            // The exception would quote the link.
        }
        throw new SourceUnavailableException("Microsoft Graph gave an unusable next page");
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private static HttpRequestContext request(String path, Map<String, String> query) {
        return new HttpRequestContext(path.endsWith(MEMBER_PATH) ? ADVANCED : PLAIN, query, "GET", path, null);
    }

    private JsonNode get(String path, Map<String, String> query) throws SourceUnavailableException {
        try {
            return page(graph.request(request(path, query)).getBody());
        } catch (SourceUnavailableException unusable) {
            throw unusable;
        } catch (InterruptedException interrupted) {
            throw interrupted();
        } catch (Exception failed) {
            throw new SourceUnavailableException("Microsoft Graph could not be reached");
        }
    }

    private static SourceUnavailableException interrupted() {
        Thread.currentThread().interrupt();
        return new SourceUnavailableException("The Microsoft Graph request was interrupted");
    }

    private static JsonNode page(HttpResponseContext reply) throws SourceUnavailableException {
        if (reply == null || reply.status() == null) {
            throw new SourceUnavailableException("Microsoft Graph could not be reached");
        }
        if (reply.status() != 200) {
            throw new SourceUnavailableException("Microsoft Graph refused the request with status " + reply.status());
        }
        var body = reply.body();
        if (reply.failure() != null || body == null || !body.isObject() || !body.path("value").isArray()) {
            throw new SourceUnavailableException("Microsoft Graph answered unusably");
        }
        return body;
    }

    private JsonNode iam(String realm, String operation, String authorization, Map<String, ?> parameters)
            throws SourceUnavailableException {
        Iam.Reply reply;
        try {
            reply = iam.call(realm, operation, authorization, parameters);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new SourceUnavailableException("IAM's " + operation + " call was interrupted");
        } catch (Exception failed) {
            throw new SourceUnavailableException("IAM's " + operation + " call failed");
        }
        if (reply == null || reply.status() != 200 || reply.body() == null) {
            throw new SourceUnavailableException("IAM refused the " + operation + " call with status "
                    + (reply == null ? "unknown" : reply.status()));
        }
        return reply.body();
    }

    /** The object's ID in lower case. */
    private static String id(JsonNode object) throws SourceUnavailableException {
        var id = text(object, "id");
        if (id == null || !GUID.matcher(id).matches()) {
            throw new SourceUnavailableException("Microsoft Graph gave an object without an ID");
        }
        return id.toLowerCase(Locale.ROOT);
    }

    /** A flag that must be present, or, when it is {@code optional}, is false while absent or null. */
    private static boolean flag(JsonNode object, String field, boolean optional) throws SourceUnavailableException {
        var value = object.get(field);
        if (optional && (value == null || value.isNull())) return false;
        if (value == null || !value.isBoolean()) {
            throw new SourceUnavailableException("Microsoft Graph gave an object without " + field);
        }
        return value.booleanValue();
    }

    /** The field's text, or null when it is missing, blank or not text. */
    private static String text(JsonNode node, String field) {
        var value = node.get(field);
        return value != null && value.isString() && !value.stringValue().isBlank() ? value.stringValue() : null;
    }

    @Override public String toString() { return "GraphDirectorySource[" + name + "]"; }
}
