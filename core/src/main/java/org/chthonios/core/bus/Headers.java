package org.chthonios.core.bus;

/**
 * Custom headers used across the bus as parameters and message metadata.
 *
 * @since 1.0.0
 */
public class Headers {

    public static final String ATTACHMENTS_ID = "x-chth-attachments-id";

    public static final String CACHE_IDLE = "x-chth-cache-idle";
    public static final String CACHE_INDEX = "x-chth-cache-index";
    public static final String CACHE_KEY = "x-chth-cache-key";
    public static final String CACHE_NAMESPACE = "x-chth-cache-namespace";
    public static final String CACHE_OPERATION = "x-chth-cache-operation";
    public static final String CACHE_OPERATION_ADD = "add";
    public static final String CACHE_OPERATION_CLEAR = "clear";
    public static final String CACHE_OPERATION_DEQUEUE = "dequeue";
    public static final String CACHE_OPERATION_ENQUEUE = "enqueue";
    public static final String CACHE_OPERATION_EVICT = "evict";
    public static final String CACHE_OPERATION_FIRST = "first";
    public static final String CACHE_OPERATION_GET = "get";
    public static final String CACHE_OPERATION_LAST = "last";
    public static final String CACHE_OPERATION_LIST = "list";
    public static final String CACHE_OPERATION_MAP = "map";
    public static final String CACHE_OPERATION_POP = "pop";
    public static final String CACHE_OPERATION_PUSH = "push";
    public static final String CACHE_OPERATION_PUT = "put";
    public static final String CACHE_OPERATION_REMOVE = "remove";
    public static final String CACHE_OPERATION_SIZE = "size";
    public static final String CACHE_SIZE = "x-chth-cache-size";
    public static final String CACHE_TTL = "x-chth-cache-ttl";

    public static final String CLI_ARGS = "x-chth-cli-arg";
    public static final String CLI_PROP_MSG_PREFIX = "messages.properties";
    public static final String CLI_CHANNEL = "x-chth-cli-channel";
    public static final String CLI_COMMAND_LINE = "x-chth-cli-command-line";

    public static final String CONTENT_TYPE = "x-chth-content-type";

    /** Authenticates a cluster peer for one HTTP hop. The message binding consumes this credential. */
    public static final String CLUSTER_PASSPHRASE = "x-chth-cluster-passphrase";
    public static final String CORRELATION_ID = "x-chth-correlation-id";

    public static final String DATASTORE_KEY = "x-chth-datastore-key";
    public static final String DATASTORE_NAMESPACE = "x-chth-datastore-namespace";
    public static final String DATASTORE_OPERATION = "x-chth-datastore-operation";
    public static final String DATASTORE_OPERATION_CLEAR = "clear";
    public static final String DATASTORE_OPERATION_GET = "get";
    public static final String DATASTORE_OPERATION_MAP = "map";
    public static final String DATASTORE_OPERATION_MNEMONIC = "mnemonic";
    public static final String DATASTORE_OPERATION_PUT = "put";
    public static final String DATASTORE_OPERATION_REMOVE = "remove";
    public static final String DATASTORE_OPERATION_SEQUENCE = "sequence";
    public static final String DATASTORE_SEQUENCE_MNEMONIC = "x-chth-datastore-sequence-mnemonic";
    public static final String DATASTORE_SEQUENCE_MNEMONIC_RANDOM = "x-chth-datastore-sequence-mnemonic-random";
    public static final String DATASTORE_SEQUENCE_MNEMONIC_SALT = "x-chth-datastore-sequence-mnemonic-salt";
    public static final String DATASTORE_SEQUENCE_TYPE = "x-chth-datastore-sequence-type";

    public static final String ENCODING = "x-chth-encoding";

    public static final String ENCRYPTION_ALGORITHM = "x-chth-encryption-algorithm";
    public static final String ENCRYPTION_ITERATIONS = "x-chth-encryption-iterations";
    public static final String ENCRYPTION_OPERATION = "x-chth-encryption-operation";
    public static final String ENCRYPTION_OPERATION_ALGORITHMS = "algorithms";
    public static final String ENCRYPTION_OPERATION_DECRYPT = "decrypt";
    public static final String ENCRYPTION_OPERATION_DIGEST = "digest";
    public static final String ENCRYPTION_OPERATION_ENCRYPT = "encrypt";
    public static final String ENCRYPTION_PASSPHRASE = "x-chth-encryption-passphrase";
    public static final String ENCRYPTION_SALT = "x-chth-encryption-salt";

    public static final String CHTHONIOS_QUERY_LIMIT = "x-chth-query-limit";
    public static final String CHTHONIOS_QUERY_OFFSET = "x-chth-query-offset";

    public static final String EXCEPTION = "x-chth-exception";
    public static final String EXCEPTION_HTTP_RESPONSE = "x-chth-exception-http-response";
    public static final String EXCEPTION_HTTP_RESPONSE_CODE = "x-chth-exception-http-response-code";
    public static final String EXCEPTION_HTTP_RESPONSE_STATUS = "x-chth-exception-http-response-status";
    public static final String EXCEPTION_MESSAGE = "x-chth-exception-message";
    public static final String EXCEPTION_TRACE = "x-chth-exception-trace";

    public static final String HTTP_OPERATION_BASIC_REQUEST = "basicRequest";
    public static final String HTTP_OPERATION_PARALLEL_REQUEST = "parallelRequest";

    public static final String HEALTH_CATEGORY = "x-chth-health-category";

    public static final String IAC_ANNOTATION_KEY = "x-chth-iac-annotation-key";
    public static final String IAC_API_VERSION = "x-chth-iac-api-version";
    public static final String IAC_DOCUMENT_DOWNLOAD = "x-chth-iac-document-download";
    public static final String IAC_DRY_RUN = "x-chth-iac-dry-run";
    public static final String IAC_EVENT_API_VERSION = "x-chth-iac-event-api-version";
    public static final String IAC_EVENT_EXEC_CONTEXT = "x-chth-iac-event-execute-context";
    public static final String IAC_EVENT_EXEC_RESULT = "x-chth-iac-event-execute-result";
    public static final String IAC_EVENT_ID = "x-chth-iac-event-id";
    public static final String IAC_EVENT_KIND = "x-chth-iac-event-kind";
    public static final String IAC_EVENT_NAME = "x-chth-iac-event-name";
    public static final String IAC_EVENT_NAMESPACE = "x-chth-iac-event-namespace";
    public static final String IAC_EVENT_RESOURCE_ID = "x-chth-iac-event-resource-id";
    public static final String IAC_EVENT_TIMESTAMP = "x-chth-iac-event-timestamp";
    public static final String IAC_EVENT_VERB = "x-chth-iac-event-verb";
    public static final String IAC_KIND = "x-chth-iac-kind";
    public static final String IAC_LABEL_KEY = "x-chth-iac-label-key";
    public static final String IAC_NAME = "x-chth-iac-name";
    public static final String IAC_NAMESPACE = "x-chth-iac-namespace";
    public static final String IAC_RELATIONSHIP = "x-chth-iac-relationship";
    public static final String IAC_RETRY_COUNT = "x-chth-iac-retry-count";
    public static final String IAC_REVISION_END = "x-chth-iac-end-revision";
    public static final String IAC_REVISION_START = "x-chth-iac-start-revision";
    public static final String IAC_SUB_KIND = "x-chth-iac-sub-kind";
    public static final String IAC_TIMESTAMP_FROM = "x-chth-iac-from-timestamp";
    public static final String IAC_TIMESTAMP_TO = "x-chth-iac-to-timestamp";
    public static final String IAC_TO_NAME = "x-chth-iac-to-name";
    public static final String IAC_TO_NAMESPACE = "x-chth-iac-to-namespace";
    public static final String IAC_VERB = "x-chth-iac-verb";

    public static final String IAM_AUTH_DETAILS = "x-chth-iam-auth-details";
    public static final String IAM_AUTH_ROLES = "x-chth-iam-auth-roles";
    public static final String IAM_AUTH_SUBJECT = "x-chth-iam-auth-subject";
    /** The caller's HTTP Authorization value, for an operation of a realm. It is never sent back. */
    public static final String IAM_AUTHORIZATION = "x-chth-iam-authorization";
    public static final String IAM_CRYPTOGRAPH = "x-chth-iam-cryptograph";
    public static final String IAM_OPERATION = "x-chth-iam-operation";
    public static final String IAM_OPERATION_AUTH = "auth";
    public static final String IAM_OPERATION_DETAILS = "details";
    public static final String IAM_OPERATION_ISSUE = "issue";
    public static final String IAM_OPERATION_REFRESH = "refresh";
    public static final String IAM_OPERATION_REVOKE = "revoke";
    public static final String IAM_OPERATION_TOKENS = "tokens";
    public static final String IAM_OPERATION_VERIFY = "verify";
    public static final String IAM_PASSPHRASE = "x-chth-iam-passphrase";
    public static final String IAM_PASSWORD = "x-chth-iam-password";
    public static final String IAM_REALM = "x-chth-iam-realm";
    /** The HTTP status of the reply to an operation of a realm. */
    public static final String IAM_STATUS = "x-chth-iam-status";
    public static final String IAM_TOKEN = "x-chth-iam-token";
    public static final String IAM_TOKEN_IDLE = "x-chth-iam-token-idle";
    public static final String IAM_TOKEN_TTL = "x-chth-iam-token-ttl";
    public static final String IAM_TOKEN_TYPE = "x-chth-iam-token-type";
    public static final String IAM_TOKEN_TYPE_JWT = "jwt";
    public static final String IAM_TOKEN_TYPE_UUID = "uuid";
    public static final String IAM_USER_HANDLE = "x-chth-iam-user-handle";
    public static final String IAM_USERNAME = "x-chth-iam-username";

    public static final String JWT_ALGORITHM = "x-chth-jwt-algorithm";
    public static final String JWT_AUDIENCE = "x-chth-jwt-audience";
    public static final String JWT_CLAIMS = "x-chth-jwt-claims";
    public static final String JWT_CONTENT = "x-chth-jwt-content";
    public static final String JWT_CONTENT_TYPE = "x-chth-jwt-content-type";
    public static final String JWT_EXPIRATION = "x-chth-jwt-expiration";
    public static final String JWT_HEADER = "x-chth-jwt-header";
    public static final String JWT_ID = "x-chth-jwt-id";
    public static final String JWT_INCLUDE_PRIVATE = "x-chth-jwt-include-private";
    public static final String JWT_ISSUED_AT = "x-chth-jwt-issued-at";
    public static final String JWT_ISSUER = "x-chth-jwt-issuer";
    public static final String JWT_ISSUER_PASSPHRASE = "x-chth-jwt-issuer-passphrase";
    public static final String JWT_NOT_BEFORE = "x-chth-jwt-not-before";
    public static final String JWT_OPERATION = "x-chth-jwt-operation";
    public static final String JWT_OPERATION_ISSUE = "issue";
    public static final String JWT_OPERATION_KEYS = "keys";
    public static final String JWT_OPERATION_VERIFY = "verify";
    public static final String JWT_SUBJECT = "x-chth-jwt-subject";
    public static final String JWT_TOKEN = "x-chth-jwt-token";
    public static final String JWT_TOKEN_TTL = "x-chth-jwt-ttl";

    public static final String LDAP_BASE = "x-chth-ldap-base";
    public static final String LDAP_MODIFICATION_ACTION = "x-chth-ldap-modification-action";
    public static final String LDAP_MODIFICATION_ACTION_ADD = "add";
    public static final String LDAP_MODIFICATION_ACTION_REMOVE = "remove";
    public static final String LDAP_OBJECT_DN = "x-chth-ldap-object-dn";
    public static final String LDAP_OPERATION = "x-chth-ldap-operation";
    public static final String LDAP_OPERATION_SEARCH = "search";
    public static final String LDAP_OPERATION_UPDATE_ATTRIBUTE = "update-attribute";
    public static final String LDAP_PAGE_SIZE = "x-chth-ldap-page-size";
    public static final String LDAP_SCOPE = "x-chth-ldap-scope";

    public static final String POLICY_AUDIENCE = "x-chth-policy-audience";
    public static final String POLICY_FORWARD = "x-chth-policy-forward";
    public static final String POLICY_OPERATION = "x-chth-policy-operation";
    public static final String POLICY_OPERATION_CHECK_TOKEN = "checkToken";
    public static final String POLICY_OPERATION_NOOP = "noop";
    public static final String POLICY_ROUTING_SLIP = "x-chth-policy-routing-slip";

    public static final String VERSIONS_AUDIENCE = "x-chth-versions-audience";

}
