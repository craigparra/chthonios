package org.chthonios.iam.realm.admin;

import org.chthonios.iam.realm.Realm;
import org.chthonios.iam.realm.oauth.Caller;
import org.chthonios.iam.realm.user.GroupService;
import org.chthonios.iam.realm.user.SourceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAM;

/**
 * Runs each change to a realm in one transaction, makes it take effect at once and logs who made it. Every database
 * failure is a {@link SourceUnavailableException}.
 *
 * @since 1.0.0
 */
@Component
class AdminChanges {

    private static final Logger LOG = LoggerFactory.getLogger(AdminChanges.class);

    private static final int ATTEMPTS = 5;

    private final TransactionTemplate transaction;
    private final GroupService groups;

    /**
     * @param jdbc   the IAM database
     * @param groups what remembers users' groups
     */
    AdminChanges(@Qualifier(JDBC_TEMPLATE_IAM) JdbcTemplate jdbc, GroupService groups) {
        this.transaction = new TransactionTemplate(
                new JdbcTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        this.groups = groups;
    }

    /**
     * Does the same as {@link #change(Caller, String, Function, Supplier)} for a name known beforehand.
     *
     * @param admin     who makes the change
     * @param operation what the change is called
     * @param name      what is changed
     * @param work      the change
     * @param <T>       what the change answers
     * @return the answer
     */
    <T> T change(Caller admin, String operation, String name, Supplier<T> work) {
        return change(admin, operation, answer -> name, work);
    }

    /**
     * Makes a change, or none of it when the work throws.
     *
     * @param admin     who makes the change
     * @param operation what the change is called
     * @param name      finds what was changed in the answer
     * @param work      the change. It runs again when another request changed the same rows at the same time, so it
     *                  must look at what is stored each time
     * @param <T>       what the change answers
     * @return the answer
     */
    <T> T change(Caller admin, String operation, Function<T, String> name, Supplier<T> work) {
        Realm realm = admin.realm();
        T answer;
        try {
            answer = commit(realm, work);
        } finally {
            // A commit that fails may still have happened.
            groups.forget(realm);
        }
        log(admin, operation, name.apply(answer));
        return answer;
    }

    /**
     * Logs a change that has been made.
     *
     * @param admin     who made it
     * @param operation what the change is called
     * @param name      what was changed
     */
    void log(Caller admin, String operation, String name) {
        LOG.info("{} '{}' in realm '{}' by '{}'", operation, printable(name), admin.realm().name(),
                printable(admin.subject()));
    }

    /**
     * @param realm the realm
     * @param query reads from the database
     * @param <T>   what it reads
     * @return what was read
     */
    <T> T read(Realm realm, Supplier<T> query) {
        try {
            return query.get();
        } catch (DataAccessException e) {
            throw unavailable(realm, e);
        }
    }

    private <T> T commit(Realm realm, Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transaction.execute(status -> work.get());
            } catch (DuplicateKeyException | ConcurrencyFailureException e) {
                // PostgreSQL refuses everything else in a transaction once this has happened, so only a new one can
                // see what the other request stored.
                if (attempt == ATTEMPTS) {
                    throw unavailable(realm, e);
                }
            } catch (DataAccessException | TransactionException e) {
                throw unavailable(realm, e);
            }
        }
    }

    private static SourceUnavailableException unavailable(Realm realm, Exception cause) {
        return new SourceUnavailableException("The database could not be used to administer realm '" + realm.name()
                + "'", cause);
    }

    // Names may hold quotes and characters that reorder text, which could make one line look like another.
    private static String printable(String name) {
        StringBuilder text = new StringBuilder();
        name.codePoints().forEach(c -> {
            boolean plain = switch (Character.getType(c)) {
                case Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
                     Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED -> false;
                default -> c != '\'' && c != '\\';
            };
            if (plain) {
                text.appendCodePoint(c);
            } else {
                text.append("\\u%04x".formatted(c));
            }
        });
        return text.toString();
    }
}
