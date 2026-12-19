package org.chthonios.core.bus;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectWriter;
import org.chthonios.core.conf.Properties;
import org.chthonios.core.model.bom.Build;
import org.chthonios.core.model.bom.Deployment;
import org.chthonios.core.model.bom.Version;
import org.chthonios.core.sdk.Versions;
import org.apache.camel.Exchange;
import org.apache.camel.LoggingLevel;
import org.apache.camel.Processor;
import org.apache.camel.builder.RouteBuilder;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Comparator;

import static org.chthonios.core.bus.Headers.*;
import static org.chthonios.core.conf.Components.*;
import static org.chthonios.core.conf.Properties.*;

/**
 * <p>Route definitions for the Versions service, including:</p>
 * <p>
 *   PUBLIC.QUEUE.SERVICE.VERSIONS.V1
 *   PUBLIC.TOPIC.VERSIONS.V1
 * </p>
 * <p>The Versions service provides software attestation (or software bill of materials a.k.a bom),
 * including build, deployment and semantic versions for a given deployment context (such as an
 * individual microservice, deployment-bundle or complete monolith).</p>
 *
 * <p>Message requests are consumed from the PUBLIC.QUEUE.SERVICE.VERSIONS.V1 and broadcast
 * to the PUBLIC.TOPIC.VERSIONS.V1 for all load-balanced deployment replicas in a
 * cohort to report their attestation information (collected at build and deployment) for
 * gathering by the calling request in the queue.</p>
 *
 * <p>Attestation requests are scoped to the receiving deployment context with a service "audience", specified
 * in the soa.service.versions.audience property and provided by default by the
 * {@link Versions} client.  Where the audience is omitted, all running
 * deployment contexts will respond (identifying all running deployments within the service bus).</p>
 *
 * @since 1.0.0
 */
@Component
public class VersionsRoutes extends RouteBuilder implements InitializingBean {

    @Value(VERSIONS_QUEUE_ID) private String queueId;
    @Value(VERSIONS_QUEUE_URI) private String queueUri;

    @Value(VERSIONS_TOPIC_ID) private String topicId;
    @Value(VERSIONS_TOPIC_URI) private String topicUri;
    @Value(VERSIONS_DELAY) private int delay;

    @Value(Properties.VERSIONS_AUDIENCE) private String audience;
    @Value(VERSIONS_AUDIENCE_INTERNAL) private String versionsAudience;

    @Value(VERSIONS_BUILD_SEMVER) private String buildVersion;
    @Value(VERSIONS_BUILD_CHANGESET) private String buildChangeset;
    @Value(VERSIONS_BUILD_COMMIT_SHA) private String buildCommitSha;
    @Value(VERSIONS_BUILD_SHA256SUM) private String buildSha256sum;
    @Value(VERSIONS_BUILD_COMMIT_REF) private String buildCommitRef;
    @Value(VERSIONS_BUILD_TIMESTAMP) private String buildTimestamp;
    @Value(VERSIONS_BUILD_IMAGE) private String buildImage;
    @Value(VERSIONS_BUILD_PIPELINE) private String buildPipeline;

    @Value(VERSIONS_DEPLOY_CLUSTER) private String deployCluster;
    @Value(VERSIONS_DEPLOY_NAMESPACE) private String deployNamespace;
    @Value(VERSIONS_DEPLOY_SEMVER) private String deployVersion;
    @Value(VERSIONS_DEPLOY_CHANGESET) private String deployChangeset;
    @Value(VERSIONS_DEPLOY_COMMIT_SHA) private String deployCommitSha;
    @Value(VERSIONS_DEPLOY_SHA256SUM) private String deploySha256sum;
    @Value(VERSIONS_DEPLOY_COMMIT_REF) private String deployCommitRef;
    @Value(VERSIONS_DEPLOY_TIMESTAMP) private String deployTimestamp;
    @Value(VERSIONS_DEPLOY_IMAGE) private String deployImage;
    @Value(VERSIONS_DEPLOY_PIPELINE) private String deployPipeline;

    @Value(CACHE_QUEUE_URI) private String cacheUri;
    @Value(CACHE_QUEUE_URI_FWD_VERSIONS_SIZE) private String cacheUriFwdSize;
    @Value(CACHE_QUEUE_URI_FWD_VERSIONS_LIST) private String cacheUriFwdList;
    @Value(CACHE_QUEUE_URI_FWD_VERSIONS_CLEAR) private String cacheUriFwdClear;
    @Value(CACHE_QUEUE_URI_FWD_VERSIONS_PUSH) private String cacheUriFwdPush;

    ObjectMapper objectMapper;

    /**
     * Returns the {@link ObjectMapper} used for JSON serialisation of version attestation data.
     *
     * @return The configured Jackson {@link ObjectMapper} instance
     */
    public ObjectMapper getObjectMapper() {
        return objectMapper;
    }

    /**
     * Sets the {@link ObjectMapper} used for JSON serialisation of version attestation data.
     *
     * @param objectMapper The Jackson {@link ObjectMapper} to inject
     */
    @Autowired
    public void setObjectMapper(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    private String versionString;

    /**
     * Initialises the version attestation string by constructing {@link Build}, {@link Deployment},
     * and {@link Version} objects from Spring properties and serialising them to JSON. This runs
     * after all properties are set, before routes are started.
     *
     * @throws Exception If the version data cannot be serialised to JSON
     */
    public void afterPropertiesSet() throws Exception {

        Build build = new Build(
                StringUtils.isNotEmpty(buildVersion) ? buildVersion : "unknown",
                StringUtils.isNotEmpty(buildChangeset) ? buildChangeset: "unknown",
                StringUtils.isNotEmpty(buildCommitSha) ? buildCommitSha: "unknown",
                StringUtils.isNotEmpty(buildSha256sum) ? buildSha256sum: "unknown",
                StringUtils.isNotEmpty(buildCommitRef) ? buildCommitRef: "unknown",
                StringUtils.isNotEmpty(buildTimestamp) ? buildTimestamp: "unknown",
                StringUtils.isNotEmpty(buildImage) ? buildImage: "unknown",
                StringUtils.isNotEmpty(buildPipeline) ? buildPipeline: "unknown"
        );

        Deployment deployment = new Deployment(
                StringUtils.isNotEmpty(deployVersion) ? deployVersion : "unknown",
                StringUtils.isNotEmpty(deployChangeset) ? deployChangeset: "unknown",
                StringUtils.isNotEmpty(deployCommitSha) ? deployCommitSha: "unknown",
                StringUtils.isNotEmpty(deploySha256sum) ? deploySha256sum: "unknown",
                StringUtils.isNotEmpty(deployCommitRef) ? deployCommitRef: "unknown",
                StringUtils.isNotEmpty(deployTimestamp) ? deployTimestamp: "unknown",
                StringUtils.isNotEmpty(deployImage) ? deployImage: "unknown",
                StringUtils.isNotEmpty(deployPipeline) ? deployPipeline: "unknown",
                StringUtils.isNotEmpty(deployCluster) ? deployCluster: "unknown",
                StringUtils.isNotEmpty(deployNamespace) ? deployNamespace: "unknown"

        );

        Version version = new Version(
                StringUtils.isNotEmpty(versionsAudience) ? versionsAudience : audience,
                InetAddress.getLocalHost().getHostName(),
                build,
                deployment
        );

        ObjectWriter objectWriter = objectMapper.writer();
        this.versionString = objectWriter.writeValueAsString(version);
        this.versionString = objectWriter.writeValueAsString(versionString);
    }

    /**
     * Configures two routes: a queue consumer that broadcasts version requests to a topic and
     * polls for aggregated results from a cache, and a topic consumer that responds with the
     * local deployment's attestation data when the audience filter matches.
     *
     * @throws Exception If route configuration fails
     */
    @Override
    public void configure() throws Exception {


        onException(Exception.class)
                .process(EXCEPTION_PROCESSOR)
                .continued(true);

        from(this.queueUri)
                .id(this.queueId)
                .description("Versions Service")
                .process(CORRELATION_PROCESSOR)
                .setHeader(Headers.CACHE_NAMESPACE).groovy("UUID.randomUUID().toString()")
                .wireTap(this.topicUri)
                .setProperty(CACHE_SIZE).constant("-1")
                .setBody().constant("0")
                .loopDoWhile(simple("${body} != ${exchangeProperty["+CACHE_SIZE+"]}"))
                .delay(delay)
                .syncDelayed()
                .end() // end delay
                .setProperty(CACHE_SIZE).simple("${body}")
                .log(LoggingLevel.INFO,"Polling results for "+CORRELATION_ID+" ${header["+CORRELATION_ID+"]} at route "+this.queueId)
                .setHeader(CACHE_OPERATION).constant(CACHE_OPERATION_SIZE)
                .to(this.cacheUriFwdSize)
                .log(LoggingLevel.INFO,"${body} results so far for "+CORRELATION_ID+" ${header["+CORRELATION_ID+"]} at route "+this.queueId)
                .end() // end loop
                .log(LoggingLevel.INFO,"Fetching ${body} results for "+CORRELATION_ID+" ${header["+CORRELATION_ID+"]} at route "+this.queueId)
                .setHeader(CACHE_OPERATION).constant(CACHE_OPERATION_LIST)
                .to(this.cacheUriFwdList)
                .log(LoggingLevel.INFO,"Clearing results for "+CORRELATION_ID+" ${header["+CORRELATION_ID+"]} at route "+this.queueId)
                .setHeader(CACHE_OPERATION).constant(CACHE_OPERATION_CLEAR)
                .to(this.cacheUriFwdClear)
                .process(new Processor() {
                    @Override
                    public void process(Exchange exchange) throws Exception {

                        String result = (String)exchange.getMessage().getBody();

                        ArrayList<String> versionStrings = objectMapper.readValue(result, new TypeReference<ArrayList<String>>() {});
                        ArrayList<Version> versions = new ArrayList<Version> ();
                        for (String s : versionStrings) {
                            versions.add(objectMapper.readValue(s, new TypeReference<>() {
                            }));
                        }
                        versions.sort(Comparator.comparing(Version::host));

                        ObjectWriter ow = new ObjectMapper().writer();
                        exchange.getMessage().setBody(ow.writeValueAsString(versions));
                    }
                });

        from(this.topicUri)
                .id(this.topicId)
                .description("Versions Topic")
                // The client sends JSON, so no audience arrives as the text null.
                .filter().groovy("!body || body == 'null' || body == '\""+this.versionsAudience+"\"' || body == '\""+this.audience+"\"'")
                .process(CORRELATION_PROCESSOR)
                .setHeader(CACHE_OPERATION).constant(CACHE_OPERATION_PUSH)
                .setBody().constant(this.versionString)
                .to(this.cacheUriFwdPush)
                .end();
    }
}
