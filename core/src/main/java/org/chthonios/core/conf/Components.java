package org.chthonios.core.conf;

/**
 * Spring Component (Bean) names used explicitly across the bus as parameters and message metadata.
 *
 * @since 1.0.0
 */
public class Components {

    public static final String APPLICATION_BOM = "bomApplication";
    public static final String APPLICATION_CACHE = "cacheApplication";
    public static final String APPLICATION_DATASTORE = "datastoreApplication";
    public static final String APPLICATION_DB_SCHEMAS = "bdbSchemasApplication";
    public static final String APPLICATION_ENCRYPTION = "encryptionApplication";
    public static final String APPLICATION_IAC = "iacApplication";
    public static final String APPLICATION_IAM = "iamApplication";
    public static final String APPLICATION_JWT = "jwtApplication";
    public static final String APPLICATION_LDAP = "ldapApplication";
    public static final String APPLICATION_POLICY = "policyApplication";
    public static final String APPLICATION_CLI = "cliApplication";

    public static final String ATTACHMENTS_PROCESSOR = "AttachmentsProcessor";

    public static final String AUTHENTICATION_DETAILS_PROCESSOR = "AuthenticationDetailsProcessor";

    public static final String CACHE_IDEMPOTENT_REPOSITORY_DAY = "cacheIdempotentRepository1d";
    public static final String CACHE_IDEMPOTENT_REPOSITORY_HOUR = "cacheIdempotentRepository1h";
    public static final String CACHE_IDEMPOTENT_REPOSITORY_WEEK = "cacheIdempotentRepository1w";
    public static final String CACHE_HZ_REMOTE_INSTANCE = "CacheHazelcastRemoteInstance";
    public static final String CACHE_ROUTES = "CacheRoutes";
    public static final String CACHE_SERVICE = "CacheService";

    public static final String CLI_PROCESSOR = "CliProcessor";

    public static final String CORRELATION_PROCESSOR = "CorrelationProcessor";

    public static final String DATASOURCE_DATASTORE = "datastoreDatasource";
    public static final String DATASOURCE_DEFAULTDB = "defaultDbDatasource";
    public static final String DATASOURCE_IAC = "iacDatasource";
    public static final String DATASOURCE_IAM = "iamDatasource";

    public static final String DATASTORE_IDEMPOTENT_REPOSITORY = "datastoreIdempotentRepository";
    public static final String DATASTORE_FLYWAY_MIGRATIONS = "datastoreFlywayMigrations";
    public static final String DATASTORE_RESERVED_NAMESPACES = "datastoreReservedNamespaces";

    public static final String DEPLOYMENT_BUNDLE_STANDALONE = "allInOneDeployment";

    public static final String ENCRYPTION_ROUTES = "EncryptionRoutes";

    public static final String EXCEPTION_PROCESSOR = "ExceptionProcessor";

    public static final String FLYWAY_DATASTORE = "datastoreFlyway";
    public static final String FLYWAY_IAC = "iacFlyway";
    public static final String FLYWAY_IAM = "iamFlyway";

    public static final String GITLAB_ROUTES = "GitLabRoutes";

    public static final String HTTP_EXCEPTION_PROCESSOR = "HttpExceptionProcessor";
    public static final String HTTP_RESPONSE_PROCESSOR = "HttpResponseProcessor";

    public static final String IAC_API_VERSIONS_PACKAGE_MAP = "apiVersionPackageMap";
    public static final String IAC_DOCUMENT_STORES = "documentStores";
    public static final String IAC_FLYWAY_MIGRATIONS = "iacFlywayMigrations";
    public static final String IAC_REPOSITORY_DB = "dbRepository";
    public static final String IAC_REPOSITORY_KUBERNETES = "k8sRepository";
    public static final String IAC_REPOSITORY_LDAP = "ldapResourceRepository";
    public static final String IAC_RESOURCE_SERVICE = "resourceService";
    public static final String IAC_TEMPLATE_ENGINE_HTML = "htmlTemplateEngine";
    public static final String IAC_TEMPLATE_ENGINE_JS = "jsTemplateEngine";
    public static final String IAC_TEMPLATE_ENGINE_TEXT = "textTemplateEngine";

    public static final String IAM_FLYWAY_MIGRATIONS = "iamFlywayMigrations";
    public static final String IAM_LDAP_AUTH_MANAGER = "chth";
    public static final String IAM_LDAP_AUTH_MANAGER_PRIV = "chthpriv";
    public static final String IAM_LDAP_AUTH_MANAGER_SVC = "chthsvc";
    public static final String IAM_LDAP_CONTEXT = "iamLdapContext";
    public static final String IAM_LDAP_CONTEXT_SOURCE_ALT = "iamContextSourceAlt";
    public static final String IAM_LDAP_REPOSITORIES = "iamLdapRepositories";
    public static final String IAM_LDAP_TEMPLATE = "iamLdapTemplate";
    public static final String IAM_ROUTES = "iamRoutes";
    public static final String IAM_TRUSTED_ROUTES = "iamTrustedRoutes";

    public static final String JDBC_TEMPLATE_DATASTORE = "datastoreJdbcTemplate";
    public static final String JDBC_TEMPLATE_IAC = "iacJdbcTemplate";
    public static final String JDBC_TEMPLATE_IAM = "iamJdbcTemplate";


    public static final String LDAP_CONTEXT = "ldapContext";
    public static final String LDAP_CONTEXT_SOURCE_ALT = "contextSourceAlt";
    public static final String LDAP_PROPERTIES_ALT = "ldapPropertiesAlt";
    public static final String LDAP_ROUTES = "LdapRoutes";
    public static final String LDAP_UPDATE_PROCESSOR = "LdapUpdateProcessor";
    public static final String LDAP_REPOSITORIES = "LdapRepositories";

    public static final String PACKAGE_CACHE = "org.chthonios.cache";
    public static final String PACKAGE_CACHE_BUS = "org.chthonios.cache.bus";
    public static final String PACKAGE_CACHE_SDK = "org.chthonios.cache.sdk";
    public static final String PACKAGE_CACHE_SERVICE = "org.chthonios.cache.service";
    public static final String PACKAGE_CLI= "org.chthonios.cli";
    public static final String PACKAGE_CLI_SDK= "org.chthonios.cli.sdk";
    public static final String PACKAGE_CORE_API = "org.chthonios.core.api";
    public static final String PACKAGE_CORE_ATTACHMENTS = "org.chthonios.core.attachments";
    public static final String PACKAGE_CORE_BUS = "org.chthonios.core.bus";
    public static final String PACKAGE_CORE_CONF_JACKSON = "org.chthonios.core.conf.jackson";
    public static final String PACKAGE_CORE_CONF_OPENAPI = "org.chthonios.core.conf.openapi";
    public static final String PACKAGE_CORE_CONF_ZOOKEEPER = "org.chthonios.core.conf.zookeeper";
    public static final String PACKAGE_CORE_LANG = "org.chthonios.core.lang";
    public static final String PACKAGE_CORE_SDK = "org.chthonios.core.sdk";
    public static final String PACKAGE_DATABASE = "org.chthonios.database";
    public static final String PACKAGE_DATASTORE = "org.chthonios.datastore";
    public static final String PACKAGE_DATASTORE_SDK = "org.chthonios.datastore.sdk";
    public static final String PACKAGE_ENCRYPTION = "org.chthonios.encryption";
    public static final String PACKAGE_CHTHONIOS = "org.chthonios";
    public static final String PACKAGE_ENCRYPTION_SDK = "org.chthonios.encryption.sdk";
    public static final String PACKAGE_ENCRYPTION_SERVICE = "org.chthonios.encryption.service";
    public static final String PACKAGE_GITLAB_SDK = "org.chthonios.gitlab.sdk";
    public static final String PACKAGE_IAC = "org.chthonios.iac";
    public static final String PACKAGE_IAC_SDK = "org.chthonios.iac.sdk";
    public static final String PACKAGE_IAM = "org.chthonios.iam";
    public static final String PACKAGE_IAM_SDK = "org.chthonios.iam.sdk";
    public static final String PACKAGE_JWT = "org.chthonios.jwt";
    public static final String PACKAGE_JWT_SDK = "org.chthonios.jwt.sdk";
    public static final String PACKAGE_KUBERNETES_SDK = "org.chthonios.kubernetes.sdk";
    public static final String PACKAGE_LDAP = "org.chthonios.ldap";
    public static final String PACKAGE_LDAP_BUS = "org.chthonios.ldap.bus";
    public static final String PACKAGE_LDAP_MODEL = "org.chthonios.ldap.model";
    public static final String PACKAGE_LDAP_SERVICE = "org.chthonios.ldap.service";
    public static final String PACKAGE_LDAP_SDK = "org.chthonios.ldap.sdk";

    public static final String PACKAGE_POLICY = "org.chthonios.policy";
    public static final String PACKAGE_TEST = "org.chthonios.test";
    public static final String PACKAGE_TEST_CONF_HAZELCAST = "org.chthonios.test.conf.hazelcast";
    public static final String PACKAGE_TEST_CONF_ZOOKEEPER = "org.chthonios.test.conf.zookeeper";

    public static final String POLICY_OPERATION_ROLES = "policyOperationRoles";

}
