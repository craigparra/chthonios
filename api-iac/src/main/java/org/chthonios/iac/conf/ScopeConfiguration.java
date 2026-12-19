package org.chthonios.iac.conf;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.chthonios.core.conf.Components.DATASOURCE_IAC;

/** Configures the transactions that resource scopes depend on. */
@Configuration(proxyBeanMethods = false)
public class ScopeConfiguration {
    /** Provides serializable transactions on the IAC database that roll back when a commit fails. */
    @Bean
    public TransactionTemplate scopeTransaction(@Qualifier(DATASOURCE_IAC) DataSource source) {
        var manager = new JdbcTransactionManager(source);
        manager.setRollbackOnCommitFailure(true);
        var transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        return transaction;
    }
}
