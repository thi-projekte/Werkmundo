package de.werkmundo.user.application;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "customer_number_counter")
public class CustomerNumberCounter extends PanacheEntityBase {

    @Id
    @Column(name = "year_month", length = 6)
    public String yearMonth;

    @Column(name = "last_number", nullable = false)
    public int lastNumber;
}
