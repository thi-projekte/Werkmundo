package de.werkmundo.user.application;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.transaction.Transactional;
import org.hibernate.Session;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

@ApplicationScoped
public class CustomerNumberGenerator {

    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    private static final String SQL = """
            INSERT INTO customer_number_counter (year_month, last_number)
            VALUES (?1, 1)
            ON CONFLICT (year_month)
            DO UPDATE SET last_number = customer_number_counter.last_number + 1
            RETURNING last_number
            """;

    @Inject
    EntityManager entityManager;

    @Transactional(Transactional.TxType.MANDATORY)
    public String nextNumber() {
        String month = YearMonth.now(ZONE)
                .format(DateTimeFormatter.ofPattern("yyyyMM"));

        int value;
        String databaseProductName = entityManager.unwrap(Session.class).doReturningWork(
                connection -> connection.getMetaData().getDatabaseProductName()
        );

        if (databaseProductName.toLowerCase(Locale.ROOT).contains("postgresql")) {
            Number number = (Number) entityManager.createNativeQuery(SQL)
                    .setParameter(1, month)
                    .getSingleResult();
            value = number.intValue();
        } else {
            CustomerNumberCounter counter = entityManager.createQuery(
                            "select c from CustomerNumberCounter c where c.yearMonth = :month",
                            CustomerNumberCounter.class
                    )
                    .setParameter("month", month)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .getResultStream()
                    .findFirst()
                    .orElse(null);

            if (counter == null) {
                counter = new CustomerNumberCounter();
                counter.yearMonth = month;
                counter.lastNumber = 1;
                entityManager.persist(counter);
                value = 1;
            } else {
                counter.lastNumber = Math.addExact(counter.lastNumber, 1);
                value = counter.lastNumber;
            }
        }
        if (value > 9999) {
            throw new IllegalStateException("Monthly customer number limit exceeded");
        }

        return String.format(Locale.ROOT, "KD-%s-%04d", month, value);
    }
}
