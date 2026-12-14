package org.chthonios.core.conf;

/**
 * Default property values used across the bus from Spring {@literal @}Value annotations.
 *
 * @since 1.0.0
 */
public class Properties {

    public static final String CAMEL_COMPONENT_HZ_CLUSTER_ADDRESS_1 = "${camel.component.hazelcast.cluster.address.1:127.0.0.1:5701}";
    public static final String CAMEL_COMPONENT_HZ_CLUSTER_ADDRESS_2 = "${camel.component.hazelcast.cluster.address.2:0}";
    public static final String CAMEL_COMPONENT_HZ_CLUSTER_ADDRESS_3 = "${camel.component.hazelcast.cluster.address.3:0}";
    public static final String CAMEL_COMPONENT_HZ_CLUSTER_ADDRESS_4 = "${camel.component.hazelcast.cluster.address.4:0}";
    public static final String CAMEL_COMPONENT_HZ_CLUSTER_NAME = "${camel.component.hazelcast.cluster.name:hazelcast}";

    /** When false, routes that would be wrapped in a Camel {@code master:} endpoint consume directly (single instance, no cluster service). */
    public static final String CAMEL_MASTER_ENABLED = "${chthonios.camel.master.enabled:true}";

    /** The Chthonios passphrase (env CHTHONIOS_PASSPHRASE): the key of the primer {@code chthonios} Cryptograph. Empty means generate one on first start. */
    public static final String CHTHONIOS_PASSPHRASE = "${chthonios.passphrase:}";

    public static final String CAMEL_COMPONENT_ZK_SERVICE_BASE_PATH = "${camel.component.zookeeper.cluster.service.base-path:0.0.0.0:2181}";
    public static final String CAMEL_COMPONENT_ZK_SERVICE_ID = "${camel.component.zookeeper.cluster.service.id:camel}";
    public static final String CAMEL_COMPONENT_ZK_SERVICE_NODES = "${camel.component.zookeeper.cluster.service.nodes:/camel/cluster}";

    // esb.*
    public static final String ATTACHMENTS_API_OPERATION_PATH = "${chthonios.service.attachment.api.operation.path:/attachments}";
    public static final String ATTACHMENTS_API_PATH = "${chthonios.service.attachment.api.path:}";

    public static final String AUDIENCE_ATTACHMENTS = "${chthonios.service.cache.audience:https://service-attachments-v1.dev.chthonios.org}";
    public static final String AUDIENCE_BOM = "${chthonios.service.cache.audience:https://service-bom-v1.dev.chthonios.org}";
    public static final String AUDIENCE_CACHE = "${chthonios.service.cache.audience:https://service-cache-v1.dev.chthonios.org}";
    public static final String AUDIENCE_CLI = "${chthonios.service.cache.audience:https://service-cli-v1.dev.chthonios.org}";
    public static final String AUDIENCE_DATASTORE = "${chthonios.service.cache.audience:https://service-datastore-v1.dev.chthonios.org}";
    public static final String AUDIENCE_ENCRYPTION = "${chthonios.service.encryption.audience:https://service-encryption-v1.dev.chthonios.org}";
    public static final String AUDIENCE_IAC = "${chthonios.service.iac.audience:https://service-iac-v1.dev.chthonios.org}";
    public static final String AUDIENCE_IAM = "${chthonios.service.iam.audience:https://service-iam-v1.dev.chthonios.org}";
    public static final String AUDIENCE_JWT = "${chthonios.service.jwt.audience:https://service-jwt-v1.dev.chthonios.org}";

    public static final String BOM_SERVICE_NAME = "${chthonios.service.name.bom:service-attestation}";

    public static final String CACHE_API_PATH = "${chthonios.service.cache.api.path:}";
    public static final String CACHE_DEFAULT_IDLE = "${chthonios.service.cache.default.idle.seconds:1800}";
    public static final String CACHE_DEFAULT_ITERATIONS = "${chthonios.service.cache.default.iterations:1}";
    public static final String CACHE_DEFAULT_NAMESPACE = "${chthonios.service.cache.default.namespace:default}";
    public static final String CACHE_DEFAULT_TTL = "${chthonios.service.cache.default.ttl.seconds:1800}";
    public static final String CACHE_NAMESPACE = "${chthonios.service.cache.namespace:chthonios:cache}";
    public static final String CACHE_NAMESPACE_IDLE = "${chthonios.service.cache.namespace.idle.seconds:1800}";
    public static final String CACHE_NAMESPACE_ITERATIONS = "${chthonios.service.cache.namespace.iterations:1}";
    public static final String CACHE_NAMESPACE_PASSPHRASE = "${chthonios.service.cache.namespace.passphrase:changeit}";
    public static final String CACHE_NAMESPACE_RESERVED_ADMIN = "${chthonios.service.cache.namespace.reserved.admin:chthonios:admin}";
    public static final String CACHE_NAMESPACE_RESERVED_IAM = "${chthonios.service.cache.namespace.reserved.iam:chthonios:iam}";
    public static final String CACHE_NAMESPACE_RESERVED_IAM_PASSPHRASE = "${chthonios.service.cache.namespace.reserved.iam.passphrase:changeit}";
    public static final String CACHE_NAMESPACE_RESERVED_JWT = "${chthonios.service.cache.namespace.reserved.jwt:chthonios:jwt}";
    public static final String CACHE_NAMESPACE_RESERVED_JWT_PASSPHRASE = "${chthonios.service.cache.namespace.reserved.jwt.passphrase:changeit}";
    public static final String CACHE_NAMESPACE_TTL = "${chthonios.service.cache.namespace.ttl.seconds:1800}";
    public static final String CACHE_QUEUE_ID = "${chthonios.service.cache.queue.id:Cache - Service - Public (API)}";
    public static final String CACHE_QUEUE_ID_RECYCLE = "${chthonios.service.cache.recycle.id:Cache - Recycle}";
    public static final String CACHE_QUEUE_URI = "${chthonios.service.cache.queue.uri:jms:queue:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1}";
    public static final String CACHE_QUEUE_URI_RECYCLE = "${chthonios.service.cache.recycle.uri:jms:queue:PUBLIC.QUEUE.SERVICE.CACHE.V1.RECYCLE}";
    public static final String CACHE_QUEUE_URI_FWD_VERSIONS_CLEAR = "${chthonios.service.cache.queue.uri.fwd.versions.clear:jms:queue:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1?requestTimeout=20000}";
    public static final String CACHE_QUEUE_URI_FWD_VERSIONS_LIST = "${chthonios.service.cache.queue.uri.fwd.versions.list:jms:queue:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1?requestTimeout=20000}";
    public static final String CACHE_QUEUE_URI_FWD_VERSIONS_PUSH = "${chthonios.service.cache.queue.uri.fwd.versions.push:jms:queue:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1?requestTimeout=20000}";
    public static final String CACHE_QUEUE_URI_FWD_VERSIONS_SIZE = "${chthonios.service.cache.queue.uri.fwd.versions.size:jms:queue:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1}";
    public static final String CACHE_QUEUE_URI_SDK = "${chthonios.service.cache.queue.uri.sdk:jms:queue:PUBLIC.QUEUE.SERVICE.CACHE.REQ.V1}";
    public static final String CACHE_RECYCLE_QUARTZ_CRONTAB = "${chthonios.service.cache.namespace.recycle.quartz.cron.tab:0+0+0+?+*+MON-SUN}";
    public static final String CACHE_RECYCLE_QUARTZ_ID = "${chthonios.service.cache.namespace.recycle.quartz.id:Cache - Recycle Schedule}";
    public static final String CACHE_RECYCLE_QUARTZ_URI = "${chthonios.service.cache.namespace.recycle.quartz.uri:master:cache/v1/recycle:quartz:PRIVILEGED.QUEUE.SERVICE.CACHE.V1.RECYCLE?cron=}";
    public static final String CACHE_SERVICE_NAME = "${chthonios.service.name.cache:service-cache}";
    public static final String CACHE_TOPIC_ID_LOCAL_INVALIDATE = "${chthonios.service.cache.topic.local.id:Cache - Local Invalidate}";
    public static final String CACHE_TOPIC_URI_LOCAL_INVALIDATE = "${chthonios.service.cache.topic.local.uri:jms:topic:PUBLIC.TOPIC.SERVICE.CACHE.V1.LOCAL.INVALIDATE?concurrentConsumers=1&maxConcurrentConsumers=1}";

    public static final String CLI_API_PATH = "${chthonios.service.cli.api.path:}";
    public static final String CLI_BASIC_AUTH = "${chthonios.service.cli.basic-auth:false}";
    public static final String CLI_QUEUE_ID = "${chthonios.service.cli.id:CLI - (Command Line Interface) Service - Public | Internal (API)}";
    public static final String CLI_QUEUE_URI = "${chthonios.service.cli.uri:jms:queue:PUBLIC.QUEUE.SERVICE.CLI.REQ.V1}";
    public static final String CLI_QUEUE_URI_SDK = "${chthonios.service.cli.uri.sdk:jms:queue:PUBLIC.QUEUE.SERVICE.CLI.REQ.V1?requestTimeout=60000}";
    public static final String CLI_SERVICE_NAME = "${chthonios.service.name.cli:service-cli}";

    public static final String DATABASE_DATASTORE_PASSWORD_BLUE = "${chthonios.service.dbschemas.db.flyway.placeholders.datastore.password.blue:store}";
    public static final String DATABASE_DATASTORE_PASSWORD_GREEN = "${chthonios.service.dbschemas.db.flyway.placeholders.datastore.password.green:store}";
    public static final String DATABASE_DEFAULTDB_FLYWAY_LOCATIONS = "${chthonios.service.dbschemas.db.flyway.locations:classpath:db/migration/defaultdb/h2}";
    public static final String DATABASE_DEFAULTDB_PREFIX = "chthonios.service.dbschemas.db";
    public static final String DATABASE_IAC_PASSWORD_BLUE = "${chthonios.service.dbschemas.db.flyway.placeholders.iac.password.blue:iac}";
    public static final String DATABASE_IAC_PASSWORD_GREEN = "${chthonios.service.dbschemas.db.flyway.placeholders.iac.password.green:iac}";
    public static final String DATABASE_IAM_PASSWORD_BLUE = "${chthonios.service.dbschemas.db.flyway.placeholders.iam.password.blue:iam}";
    public static final String DATABASE_IAM_PASSWORD_GREEN = "${chthonios.service.dbschemas.db.flyway.placeholders.iam.password.green:iam}";
    public static final String DATABASE_QUERY_LIMIT_DEFAULT = "${chthonios.service.dbschemas.db.flyway.placeholders.query.limit.default:1000}";
    public static final String DATABASE_SERVICE_NAME = "${chthonios.service.name.dbschemas:db-databases}";

    public static final String DATASTORE_API_PATH = "${chthonios.service.datastore.api.path:}";
    public static final String DATASTORE_DATASOURCE_PROPERTIES_PREFIX = "chthonios.service.datastore.db";
    public static final String DATASTORE_IAC = "${chthonios.service.datastore.namespace.iac:chthonios:datastore:iac}";
    public static final String DATASTORE_IAC_SECRET = "${chthonios.service.datastore.namespace.secret.iac:changeit}";
    public static final String DATASTORE_ITERATIONS_DEFAULT = "${chthonios.service.datastore.default.iterations:1}";
    public static final String DATASTORE_FLYWAY_LOCATIONS = "${chthonios.service.datastore.db.flyway.locations:classpath:db/migration/datastore/h2}";
    public static final String DATASTORE_NAMESPACE = "${chthonios.service.datastore.namespace:chthonios:datastore}";
    public static final String DATASTORE_NAMESPACE_DEFAULT = "${chthonios.service.datastore.default.namespace:default}";
    public static final String DATASTORE_NAMESPACE_SECRET = "${chthonios.service.datastore.namespace.secret:changeit}";
    public static final String DATASTORE_NAMESPACE_STORE = "${chthonios.service.datastore.namespace.store:chthonios:datastore:admin}";
    public static final String DATASTORE_QUEUE_ID = "${chthonios.service.datastore.queue.id:Datastore - Service - Public (API)}";
    public static final String DATASTORE_QUEUE_URI = "${chthonios.service.datastore.queue.uri:jms:queue:PUBLIC.QUEUE.SERVICE.DATASTORE.REQ.V1}";
    public static final String DATASTORE_QUEUE_URI_SDK = "${chthonios.service.datastore.queue.uri.sdk:jms:queue:PUBLIC.QUEUE.SERVICE.DATASTORE.REQ.V1}";
    public static final String DATASTORE_SEQUENCE_TYPE_DEFAULT = "${chthonios.service.datastore.default.sequence.type:numeric}";
    public static final String DATASTORE_SERVICE_NAME = "${chthonios.service.name.datastore:service-datastore}";
    public static final String DATASTORE_URL_REDIRECT = "${chthonios.service.datastore.namespace.url-redirect:chthonios:datastore:url}";
    public static final String DATASTORE_URL_REDIRECT_SECRET = "${chthonios.service.datastore.namespace.secret.url-redirect:changeit}";
    public static final String DATASTORE_USER = "${chthonios.service.datastore.namespace.user:chthonios:datastore:user}";
    public static final String DATASTORE_USER_ITERATIONS = "${chthonios.service.datastore.namespace.iterations.user:1}";
    public static final String DATASTORE_USER_SECRET = "${chthonios.service.datastore.namespace.secret.user:changeit}";

    public static final String ENCRYPTION_API_PATH = "${chthonios.service.encryption.api.path:}";
    /** Default number of digest iterations when the caller omits the count. */
    public static final String ENCRYPTION_DEFAULT_ITERATIONS = "${chthonios.service.encryption.default.iterations:1}";
    public static final String ENCRYPTION_DEFAULT_PASSPHRASE = "${chthonios.service.encryption.default.passphrase:changeit}";
    public static final String ENCRYPTION_DEFAULT_SALT = "${chthonios.service.encryption.default.salt:changeit}";
    public static final String ENCRYPTION_QUEUE_ID = "${chthonios.service.encryption.queue.id:Encryption - Service - Public (API)}";
    public static final String ENCRYPTION_QUEUE_URI = "${chthonios.service.encryption.queue.uri:jms:queue:PUBLIC.QUEUE.SERVICE.ENCRYPTION.REQ.V1}";
    public static final String ENCRYPTION_QUEUE_URI_SDK = "${chthonios.service.encryption.queue.uri.sdk:jms:queue:PUBLIC.QUEUE.SERVICE.ENCRYPTION.REQ.V1}";
    public static final String ENCRYPTION_SERVICE_NAME = "${chthonios.service.name.encryption:service-encryption}";

    public static final String EXCHANGE_PROPERTY_AUTH_DETAILS = "authenticationDetails";

    public static final String HEALTH_API_PATH = "${chthonios.service.health.api.path:}";
    public static final String HEALTH_MAX_STARTUP_ATTEMPTS = "${chthonios.service.health.max.startup.attempts:16}";
    public static final String HEALTH_QUEUE_ID = "${chthonios.service.health.queue.id:Health - Public (API)}";
    public static final String HEALTH_QUEUE_URI = "${chthonios.service.health.queue.uri:jms:queue:PUBLIC.QUEUE.SERVICE.HEALTH.REQ.V1.#{'${chthonios.service.health.category:COMMON}'.toUpperCase()}}";
    public static final String HEALTH_QUEUE_URI_SDK = "${chthonios.service.health.queue.uri.sdk:jms:queue:PUBLIC.QUEUE.SERVICE.HEALTH.REQ.V1.#{'${chthonios.service.health.category:COMMON}'.toUpperCase()}}";

    public static final String HTTP_PARALLEL_QUEUE_SUFFIX = "${chthonios.adapter.http.parallel.queue.suffix:.BATCH}";

    public static final String IAC_API_PATH = "${chthonios.service.iac.api.path:}";
    public static final String IAC_BASIC_AUTH = "${chthonios.service.iac.basic-auth:false}";
    public static final String IAC_CLIENT_ID = "${chthonios.service.iac.client.id:}";
    public static final String IAC_CLIENT_SECRET = "${chthonios.service.iac.client.secret:}";
    public static final String IAC_DATASTORE_ITERATIONS = "${chthonios.service.datastore.namespace.iterations.iac:1}";
    public static final String IAC_DATASOURCE_PROPERTIES_PREFIX = "chthonios.service.iac.db";
    public static final String IAC_DATASTORE_SALT = "${chthonios.service.datastore.namespace.salt.iac:changeit}";
    public static final String IAC_DOCUMENTS_REPLACED_RETENTION = "${chthonios.service.iac.document.replaced.retention:60s}";
    public static final String IAC_DOCUMENTS_STORE_DEFAULT_MAX_SIZE = "${chthonios.service.iac.document.stores.default.max.size:20000000}";
    public static final String IAC_EXPRESSION_ID = "${chthonios.service.iac.expression.id:IAC - Expression Processor}";
    public static final String IAC_EXPRESSION_URI = "${chthonios.service.iac.expression.uri:direct:expression}";
    public static final String IAC_FIELD_SELECTORS_ID = "${chthonios.service.iac.field.selectors.id:IAC - Field Selector Processor}";
    public static final String IAC_FIELD_SELECTORS_URI = "${chthonios.service.iac.field.selectors.uri:direct:fieldSelectors}";
    public static final String IAC_FLYWAY_LOCATIONS = "${chthonios.service.iac.db.flyway.locations:classpath:db/migration/iac/h2}";
    public static final String IAC_KNATIVE_PRODUCER_SOURCE = "${chthonios.service.iac.knative.producer.source:service-iac-v1.chthonios.svc.cluster.local}";
    public static final String IAC_MAX_TRANSACTION_RETRIES = "${chthonios.service.iac.transaction.max.retries:10}";
    public static final String IAC_NAME_MNEMONIC = "${chthonios.service.iac.name.mnemonic:true}";
    public static final String IAC_NAME_MNEMONIC_RANDOM = "${chthonios.service.iac.name.mnemonic.random:true}";
    public static final String IAC_NAME_SEQUENCE_ENABLED = "${chthonios.service.iac.name.sequence.enabled:true}";
    public static final String IAC_NAME_SEQUENCE_TYPE = "${chthonios.service.iac.name.sequence.type:base48}";
    public static final String IAC_OPERATOR_ALIASES_ID = "${chthonios.service.iac.operator.aliases.id:IAC - Aliases Operator}";
    public static final String IAC_OPERATOR_APIGROUP_ID = "${chthonios.service.iac.operator.apigroup.id:IAC - API Group Operator}";
    public static final String IAC_OPERATOR_CRD_ID = "${chthonios.service.iac.operator.crd.id:IAC - Custom Resource Definition Operator}";
    public static final String IAC_OPERATOR_CRYPTOGRAPH_ID = "${chthonios.service.iac.operator.cryptograph.id:IAC - Cryptograph Operator}";
    public static final String IAC_OPERATOR_NAMESPACE_ID = "${chthonios.service.iac.operator.namespace.id:IAC - Namespace Operator}";
    public static final String IAC_OPERATOR_RESOURCE_INDEX_POLICY_ID = "${chthonios.service.iac.operator.resourcepolicyindex.id:IAC - Resource Index Policy Operator}";
    public static final String IAC_OPERATOR_RESOURCE_LOG_ID = "${chthonios.service.iac.operator.resource.log.id:IAC - Resource Log Operator}";
    public static final String IAC_OPERATOR_RESOURCE_LOG_POLICY_BINDING_ID = "${chthonios.service.iac.operator.resourcelogpolicybinding.id:IAC - Resource Log Policy Binding Operator}";
    public static final String IAC_OPERATOR_RESOURCE_LOG_POLICY_ID = "${chthonios.service.iac.operator.resourcelogpolicy.id:IAC - Resource Log Policy Operator}";
    public static final String IAC_OPERATOR_RESOURCE_LOG_PURGE_CRONTAB = "${chthonios.service.iac.operator.resourcelog.purge.schedule.cron.tab:0+0+0+?+*+MON-SUN}";
    public static final String IAC_OPERATOR_RESOURCE_SCHEMA_ID = "${chthonios.service.iac.operator.resourceschema.id:IAC - Resource Schema Operator}";
    public static final String IAC_OPERATOR_ROLE_BINDING_ID = "${chthonios.service.iac.operator.rolebinding.id:IAC - Role Binding Operator}";
    public static final String IAC_OPERATOR_ROLE_ID = "${chthonios.service.iac.operator.role.id:IAC - Role Operator}";
    public static final String IAC_OPERATOR_ROUTE_ID = "${chthonios.service.iac.operator.route.id:IAC - Route Operator}";
    public static final String IAC_OPERATOR_RULE_SESSION_EXECUTION_ID = "${chthonios.service.iac.operator.rulesessionexecution.id:IAC - Rule Session Execution Operator}";
    public static final String IAC_OPERATOR_RULE_SESSION_ID = "${chthonios.service.iac.operator.rulesession.id:IAC - Rule Session Operator}";
    public static final String IAC_OPERATOR_RULE_SET_ID = "${chthonios.service.iac.operator.ruleset.id:IAC - Rule Set Operator}";
    public static final String IAC_OUTPUT_TRANSFORMER_ID = "${chthonios.service.iac.output.transformer.id:IAC - Output Transform Processor}";
    public static final String IAC_OUTPUT_TRANSFORMER_URI = "${chthonios.service.iac.output.transformer.uri:direct:outputTransformer}";
    public static final String IAC_PREDICATE_ID = "${chthonios.service.iac.predicate.id:IAC - Predicate Processor}";
    public static final String IAC_PREDICATE_URI = "${chthonios.service.iac.predicate.uri:direct:predicate}";
    public static final String IAC_QUEUE_ID = "${chthonios.service.iac.internal.queue.id:IAC - (Infrastructure as Code) Service - Internal (API)}";
    public static final String IAC_QUEUE_ID_DIRECT_RESOURCE_INDEXER = "${chthonios.service.iac.resource.indexer.id:IAC - Resource Index Processor}";
    public static final String IAC_QUEUE_ID_PRIVILEGED = "${chthonios.service.iac.privileged.queue.id:IAC - Privileged}";
    public static final String IAC_QUEUE_URI = "${chthonios.service.iac.internal.queue.uri:jms:queue:INTERNAL.QUEUE.SERVICE.IAC.REQ.V1?concurrentConsumers=200&maxConcurrentConsumers=200}";
    public static final String IAC_QUEUE_URI_DIRECT_RESOURCE_INDEXER = "${chthonios.service.iac.resource.indexer.uri:direct:resourceIndexer}";
    public static final String IAC_QUEUE_URI_EVENT = "${chthonios.service.iac.event.queue.uri:jms:queue:PRIVILEGED.QUEUE.SERVICE.IAC.REQ.V1.EVENT}";
    public static final String IAC_QUEUE_URI_EVENT_PARAMS = "${chthonios.service.iac.event.queue.uri.params:?concurrentConsumers=200&maxConcurrentConsumers=200}";
    public static final String IAC_QUEUE_URI_EVENT_SDK_PARAMS = "${chthonios.service.iac.event.queue.uri.sdk.params:?requestTimeout=60000}";
    public static final String IAC_QUEUE_URI_PRIVILEGED = "${chthonios.service.iac.privileged.consumer.queue.uri:jms:queue:PRIVILEGED.QUEUE.SERVICE.IAC.REQ.V1?concurrentConsumers=200&maxConcurrentConsumers=200}";
    public static final String IAC_QUEUE_URI_PRIVILEGED_FWD = "${chthonios.service.iac.privileged.producer.queue.uri.fwd:jms:queue:PRIVILEGED.QUEUE.SERVICE.IAC.REQ.V1?requestTimeout=60000}";
    public static final String IAC_QUEUE_URI_PRIVILEGED_FWD_IAC = "${chthonios.service.iac.privileged.producer.queue.uri.fwd.iac:jms:queue:PRIVILEGED.QUEUE.SERVICE.IAC.REQ.V1?requestTimeout=60000}";
    public static final String IAC_QUEUE_URI_PRIVILEGED_SDK = "${chthonios.service.iac.privileged.producer.queue.uri.sdk:jms:queue:PRIVILEGED.QUEUE.SERVICE.IAC.REQ.V1?requestTimeout=60000}";
    public static final String IAC_QUEUE_URI_SDK = "${chthonios.service.iac.uri.sdk:jms:queue:INTERNAL.QUEUE.SERVICE.IAC.REQ.V1?requestTimeout=60000}";
    public static final String IAC_REALMS = "${chthonios.service.iac.realms:default}";
    public static final String IAC_SERVICE_NAME = "${chthonios.service.name.iac:service-iac}";
    public static final String IAC_TOPIC_URI_EVENT = "${chthonios.service.iac.event.topic.uri:jms:topic:PRIVILEGED.TOPIC.SERVICE.IAC.V1.EVENT?concurrentConsumers=1&maxConcurrentConsumers=1}";

    public static final String IAM_AD_DEBUG = "${chthonios.adapter.ldap.debug:false}";
    public static final String IAM_AD_GROUP_BASE = "${chthonios.adapter.ldap.group.searchbase:ou=groups,dc=dev,dc=chthonios,dc=org}";
    public static final String IAM_AD_GROUP_SEARCH_FIELD = "${chthonios.adapter.ldap.group.searchfield:uniqueMember}";
    public static final String IAM_AD_USER_BASE = "${chthonios.adapter.ldap.user.searchbase:ou=people,dc=dev,dc=chthonios,dc=org}";
    public static final String IAM_AD_USER_BASE_PRIV = "${chthonios.adapter.ldap.user.searchbase.privileged:ou=people,dc=dev,dc=chthonios,dc=org}";
    public static final String IAM_AD_USER_BASE_SVC = "${chthonios.adapter.ldap.user.searchbase.service.accounts:ou=people,dc=dev,dc=chthonios,dc=org}";
    public static final String IAM_AD_USER_SEARCH_FIELD = "${chthonios.adapter.ldap.user.searchfield:uid}";
    public static final String IAM_API_AUTH_REALM = "${chthonios.service.iam.api.auth.realm:org.chthonios}";
    public static final String IAM_API_PATH = "${chthonios.service.iam.api.path:}";
    public static final String IAM_BASE_URL = "${chthonios.service.iam.base-url}";
    public static final String IAM_CACHE_NAMESPACE = "${chthonios.service.iam.namespace:chthonios:iam}";
    public static final String IAM_CACHE_NAMESPACE_ITERATIONS = "${chthonios.service.iam.namespace.iterations:1}";
    public static final String IAM_CACHE_NAMESPACE_SALT = "${chthonios.service.iam.namespace.salt:changeit}";
    public static final String IAM_CACHE_NAMESPACE_SECRET = "${chthonios.service.iam.namespace.secret:changeit}";
    public static final String IAM_DATASOURCE_PROPERTIES_PREFIX = "chthonios.service.iam.db";
    public static final String IAM_DIGEST_ITERATIONS = "${chthonios.service.iam.digest.iterations:1}";
    public static final String IAM_DIGEST_SALT = "${chthonios.service.iam.digest.salt:changeit}";
    public static final String IAM_FLYWAY_LOCATIONS = "${chthonios.service.iam.db.flyway.locations:classpath:db/migration/datastore/h2}";
    public static final String IAM_KEYS_PASSPHRASE = "${chthonios.service.iam.keys.passphrase:changeit}";
    public static final String IAM_LDAP_PROPERTIES = "ldapPropertiesIam";
    public static final String IAM_MAX_JWT_IDLE = "${chthonios.service.iam.max.jwt.idle:259200000}"; // 3 days
    public static final String IAM_MAX_JWT_TTL = "${chthonios.service.iam.max.jwt.ttl:604800000}"; // 7 days
    public static final String IAM_MAX_UUID_IDLE = "${chthonios.service.iam.max.uuid.idle:259200000}"; // 3 days
    public static final String IAM_MAX_UUID_TTL = "${chthonios.service.iam.max.uuid.ttl:604800000}"; // 7 days
    public static final String IAM_QUEUE_ID = "${chthonios.service.iam.queue.id:IAM - (Identity and Access Management) Service - Internal (API)}";
    public static final String IAM_QUEUE_ID_REALMS = "${chthonios.service.iam.queue.realms.id:IAM - Realms}";
    public static final String IAM_QUEUE_ID_SECURE = "${chthonios.service.iam.queue.id:IAM - Secure}";
    public static final String IAM_QUEUE_ID_TRUSTED = "${chthonios.service.iam.queue.id:IAM - Trusted}";
    public static final String IAM_QUEUE_URI = "${chthonios.service.iam.queue.uri:jms:queue:INTERNAL.QUEUE.SERVICE.IAM.REQ.V1}";
    public static final String IAM_QUEUE_URI_FWD = "${chthonios.service.iam.queue.uri.fwd:jms:queue:INTERNAL.QUEUE.SERVICE.IAM.REQ.V1}";
    public static final String IAM_QUEUE_URI_REALMS = "${chthonios.service.iam.queue.realms.uri:jms:queue:INTERNAL.QUEUE.SERVICE.IAM.REALMS.REQ.V1?explicitQosEnabled=true&replyToDeliveryPersistent=false}";
    public static final String IAM_QUEUE_URI_REALMS_SDK = "${chthonios.service.iam.queue.realms.uri.sdk:jms:queue:INTERNAL.QUEUE.SERVICE.IAM.REALMS.REQ.V1}";
    public static final String IAM_QUEUE_URI_SDK = "${chthonios.service.iam.queue.uri.sdk:jms:queue:INTERNAL.QUEUE.SERVICE.IAM.REQ.V1}";
    public static final String IAM_QUEUE_URI_SECURE = "${chthonios.service.iam.queue.secure.uri:jms:queue:INTERNAL.QUEUE.SERVICE.IAM.REQ.V1.SECURE}";
    public static final String IAM_QUEUE_URI_SECURE_SDK = "${chthonios.service.iam.queue.secure.uri.sdk:jms:queue:INTERNAL.QUEUE.SERVICE.IAM.REQ.V1.SECURE}";
    public static final String IAM_QUEUE_URI_TRUSTED = "${chthonios.service.iam.queue.trusted.uri:jms:queue:INTERNAL.QUEUE.SERVICE.IAM.REQ.V1.TRUSTED}";
    public static final String IAM_QUEUE_URI_TRUSTED_SDK = "${chthonios.service.iam.queue.trusted.uri.sdk:jms:queue:INTERNAL.QUEUE.SERVICE.IAM.REQ.V1.TRUSTED}";
    public static final String IAM_RESERVED_ISSUER_ALGORITHM = "${chthonios.service.iam.reserved.issuer.algorithm:HS256}";
    public static final String IAM_RESERVED_ISSUER_NAME = "${chthonios.service.iam.reserved.issuer.name:Chthonios}";
    public static final String IAM_RESERVED_ISSUER_SECRET = "${chthonios.service.iam.reserved.issuer.secret:changeit}";
    public static final String IAM_SERVICE_NAME = "${chthonios.service.name.iam:service-iam}";

    public static final String JWT_API_PATH = "${chthonios.service.jwt.api.path:}";
    public static final String JWT_CACHE_ITERATIONS = "${chthonios.service.jwt.cache.namespace.iterations:1}";
    public static final String JWT_CACHE_SALT = "${chthonios.service.jwt.cache.namespace.salt:changeit}";
    public static final String JWT_ISSUER_DEFAULT_TTL = "${chthonios.service.jwt.issuer.default.ttl.seconds:1800}";
    public static final String JWT_QUEUE_ID = "${chthonios.service.jwt.queue.id:JWT - (JSON Web Tokens) Service - Public (API)}";
    public static final String JWT_QUEUE_URI = "${chthonios.service.jwt.queue.uri:jms:queue:PUBLIC.QUEUE.SERVICE.JWT.REQ.V1}";
    public static final String JWT_QUEUE_URI_SDK = "${chthonios.service.jwt.queue.uri.sdk:jms:queue:PUBLIC.QUEUE.SERVICE.JWT.REQ.V1}";
    public static final String JWT_RESERVED_ISSUER_1_NAME = "${chthonios.service.jwt.reserved.issuer.1.name:Chthonios}";
    public static final String JWT_RESERVED_ISSUER_1_PASSPHRASE = "${chthonios.service.jwt.reserved.issuer.1.passphrase:changeit}";
    public static final String JWT_SERVICE_NAME = "${chthonios.service.name.jwt:service-jwt}";

    public static final String LDAP_API_PATH = "${chthonios.adapter.ldap.api.path:}";
    public static final String LDAP_EMBEDDED_LDIF = "${spring.ldap.embedded.ldif:}";
    public static final String LDAP_EMBEDDED_LDIF_DEFAULT = "classpath:ldap/chthonios.ldif";
    public static final String LDAP_DEFAULT_BASE = "${chthonios.adapter.ldap.default.base:ou=people,dc=dev,dc=chthonios,dc=org}";
    public static final String LDAP_DEFAULT_PAGE_SIZE = "${chthonios.adapter.ldap.default.page.size:1000}";
    public static final String LDAP_DEFAULT_SCOPE = "${chthonios.adapter.ldap.default.scope:subtree}";
    public static final String LDAP_GROUP_BASE = "${chthonios.adapter.ldap.group.base:dc=dev,dc=chthonios,dc=org}";
    public static final String LDAP_GROUP_QUERY_TEMPLATE = "${chthonios.adapter.ldap.group.query.template:(&(objectClass=group)%s)}";
    public static final String LDAP_PROPERTIES_PREFIX = "chthonios.adapter.ldap";
    public static final String LDAP_QUEUE_ID = "${chthonios.adapter.ldap.queue.id:LDAP - Adapter}";
    public static final String LDAP_QUEUE_URI = "${chthonios.adapter.ldap.queue.uri:jms:queue:PRIVILEGED.QUEUE.ADAPTER.INBOUND.LDAP.REQ.V1}";
    public static final String LDAP_QUEUE_URI_SDK = "${chthonios.adapter.ldap.queue.uri.sdk:jms:queue:PRIVILEGED.QUEUE.ADAPTER.INBOUND.LDAP.REQ.V1}";
    public static final String LDAP_SERVICE_NAME = "${chthonios.service.name.ldap:adapter-ldap}";
    public static final String LDAP_USER_BASE_PRIVILEGED = "${chthonios.adapter.ldap.user.base.privileged:OU=Accounts,OU=RBAC,dc=dev,dc=chthonios,dc=org}";
    public static final String LDAP_USER_BASE_SERVICE = "${chthonios.adapter.ldap.user.base.svc:OU=Service Accounts,OU=RBAC,dc=dev,dc=chthonios,dc=org}";
    public static final String LDAP_USER_BASE_STANDARD = "${chthonios.adapter.ldap.user.base.standard:OU=Accounts,dc=dev,dc=chthonios,dc=org}";
    public static final String LDAP_USER_QUERY_TEMPLATE = "${chthonios.adapter.ldap.user.query.template:(&(objectClass=user)(objectCategory=person)%s)}";

    public static final String LOGGING_THROUGHPUT_PARAMS = "${chthonios.service.logging.throughput.params:?level=INFO&groupSize=100}";

    public static final String POLICY_ENTRA_CLIENT_ID = "${chthonios.gateway.policy.entra.client-id}";
    public static final String POLICY_ENTRA_ISSUER_URI = "${chthonios.gateway.policy.entra.issuer-uri}";
    public static final String POLICY_API_PATH = "${chthonios.gateway.policy.api.path:}";
    public static final String POLICY_QUEUE_ID = "${chthonios.gateway.policy.queue.id:Policy - Gateway}";
    /** Camel route ID for claim checks that return the authenticated identity. */
    public static final String POLICY_QUEUE_ID_SERVICE = "${chthonios.service.policy.queue.id:Policy - Service}";
    /** Camel route ID for the no-op forwarding destination. */
    public static final String POLICY_QUEUE_ID_NOOP = "${chthonios.gateway.policy.queue.noop.id:Policy - No-Operation Forward}";
    public static final String POLICY_QUEUE_URI = "${chthonios.gateway.policy.queue.uri:jms:queue:INTERNAL.QUEUE.GATEWAY.POLICY.REQ.V1?concurrentConsumers=200&maxConcurrentConsumers=200}";
    /** Inbound endpoint for the policy claim-check consumer. */
    public static final String POLICY_QUEUE_URI_SERVICE = "${chthonios.service.policy.queue.uri:jms:queue:INTERNAL.QUEUE.SERVICE.POLICY.REQ.V1?concurrentConsumers=200&maxConcurrentConsumers=200}";
    public static final String POLICY_QUEUE_URI_NOOP = "${chthonios.gateway.policy.queue.noop.uri:direct:policy-forward-noop}";
    public static final String POLICY_QUEUE_URI_FWD = "${chthonios.gateway.policy.queue.uri.fwd:jms:queue:INTERNAL.QUEUE.GATEWAY.POLICY.REQ.V1?requestTimeout=60000}";
    public static final String POLICY_QUEUE_URI_FWD_IAC = "${chthonios.gateway.policy.queue.uri.fwd.iac:jms:queue:INTERNAL.QUEUE.GATEWAY.POLICY.REQ.V1?requestTimeout=60000}";
    public static final String POLICY_QUEUE_URI_FWD_IAM = "${chthonios.gateway.policy.queue.uri.fwd.iam:jms:queue:INTERNAL.QUEUE.GATEWAY.POLICY.REQ.V1}";
    /** Destination used by SDK clients to check an audience and operation. */
    public static final String POLICY_QUEUE_URI_SDK_SERVICE = "${chthonios.service.policy.queue.uri.sdk:jms:queue:INTERNAL.QUEUE.SERVICE.POLICY.REQ.V1}";
    public static final String POLICY_RESERVED_ISSUER_ALGORITHM = "${chthonios.gateway.policy.reserved.issuer.algorithm:HS256}";
    public static final String POLICY_RESERVED_ISSUER_NAME = "${chthonios.gateway.policy.reserved.issuer.name:Chthonios}";
    public static final String POLICY_RESERVED_ISSUER_SECRET = "${chthonios.gateway.policy.reserved.issuer.secret:changeit}";

    public static final String PROFILE_DEFAULT = "default";
    public static final String PROFILE_DOCKER = "docker";
    public static final String PROFILE_H2 = "h2";
    public static final String PROFILE_LOCAL = "local";
    public static final String PROFILE_NOT_H2 = "!h2";
    public static final String PROFILE_POSTGRES = "postgres";
    public static final String PROFILE_STANDALONE = "standalone";
    public static final String PROFILE_IN_MEMORY = "in-memory";
    /** Hazelcast and LDAP run embedded, in this JVM: the standalone and in-memory profiles. */
    public static final String PROFILE_EMBEDDED = "standalone | in-memory";
    /** Hazelcast and LDAP are external services. */
    public static final String PROFILE_NOT_EMBEDDED = "!standalone & !in-memory";

    public static final String BANNER_MODE = "${chthonios.main.banner-mode:CONSOLE}";

    public static final String VERSIONS_API_OPERATION_PATH = "${chthonios.service.versions.api.operation.path:/versions}";
    public static final String VERSIONS_API_PATH = "${chthonios.service.versions.api.path:}";
    public static final String VERSIONS_AUDIENCE = "${chthonios.service.versions.audience:}";
    public static final String VERSIONS_AUDIENCE_INTERNAL = "${chthonios.service.versions.audience.internal:}";
    public static final String VERSIONS_BUILD_CHANGESET = "${chthonios.service.versions.build.changeset:}";
    public static final String VERSIONS_BUILD_COMMIT_REF = "${chthonios.service.versions.build.commit_ref:}";
    public static final String VERSIONS_BUILD_COMMIT_SHA = "${chthonios.service.versions.build.commit_sha:}";
    public static final String VERSIONS_BUILD_IMAGE = "${chthonios.service.versions.build.image:}";
    public static final String VERSIONS_BUILD_PIPELINE = "${chthonios.service.versions.build.pipeline:}";
    public static final String VERSIONS_BUILD_SEMVER = "${chthonios.service.versions.build.semver:}";
    public static final String VERSIONS_BUILD_SHA256SUM = "${chthonios.service.versions.build.sha256sum:}";
    public static final String VERSIONS_BUILD_TIMESTAMP = "${chthonios.service.versions.build.timestamp:}";
    public static final String VERSIONS_DELAY = "${chthonios.service.versions.delay:1000}";
    public static final String VERSIONS_DEPLOY_CHANGESET = "${X_CHTH_VERSION_DEPLOY_CHANGESET:}";
    public static final String VERSIONS_DEPLOY_CLUSTER = "${X_CHTH_VERSION_DEPLOY_CLUSTER:}";
    public static final String VERSIONS_DEPLOY_COMMIT_REF = "${X_CHTH_VERSION_DEPLOY_COMMIT_REF:}";
    public static final String VERSIONS_DEPLOY_COMMIT_SHA = "${X_CHTH_VERSION_DEPLOY_COMMIT_SHA:}";
    public static final String VERSIONS_DEPLOY_IMAGE = "${X_CHTH_VERSION_DEPLOY_IMAGE:}";
    public static final String VERSIONS_DEPLOY_NAMESPACE = "${X_CHTH_VERSION_DEPLOY_NAMESPACE:}";
    public static final String VERSIONS_DEPLOY_PIPELINE = "${X_CHTH_VERSION_DEPLOY_PIPELINE:}";
    public static final String VERSIONS_DEPLOY_SEMVER = "${X_CHTH_VERSION_DEPLOY_SEMVER:}";
    public static final String VERSIONS_DEPLOY_SHA256SUM = "${X_CHTH_VERSION_DEPLOY_SHA256SUM:}";
    public static final String VERSIONS_DEPLOY_TIMESTAMP = "${X_CHTH_VERSION_DEPLOY_TIMESTAMP:}";
    public static final String VERSIONS_QUEUE_ID = "${chthonios.service.versions.queue.id:Versions - (Bill of Materials) Service - Public (API)}";
    public static final String VERSIONS_QUEUE_URI = "${chthonios.service.versions.queue.uri:jms:queue:PUBLIC.QUEUE.VERSIONS.REQ.V1}";
    public static final String VERSIONS_QUEUE_URI_SDK = "${chthonios.service.versions.queue.uri.sdk:jms:queue:PUBLIC.QUEUE.VERSIONS.REQ.V1?requestTimeout=180000}";
    public static final String VERSIONS_TOPIC_ID = "${chthonios.service.versions.topic.id:Versions - Topic}";
    public static final String VERSIONS_TOPIC_URI = "${chthonios.service.versions.topic.uri:jms:topic:PUBLIC.TOPIC.VERSIONS.V1?concurrentConsumers=1&maxConcurrentConsumers=1}";

    public static final String SERVLET_CONTEXT_PATH ="${server.servlet.context-path:}";
}
