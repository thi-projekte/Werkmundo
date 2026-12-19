package de.werkmundo.user.application;

import de.werkmundo.user.domain.UserEntity;
import de.werkmundo.user.domain.UserRole;
import de.werkmundo.user.domain.UserStatus;

import de.werkmundo.user.api.dto.CustomerCreateRequest;
import de.werkmundo.user.api.dto.CustomerUpdateRequest;
import io.quarkus.test.InjectMock;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@QuarkusTest
class UserServiceCustomerTest {

    @Inject
    UserService userService;

    @InjectMock
    CurrentUserService currentUserService;

    @Test
    @TestTransaction
    void customerCreationAlwaysAssignsCustomerRoleAndAuthenticatedOwner() {
        UserEntity owner = new UserEntity();
        owner.id = 8123L;
        when(currentUserService.syncUserWithDatabase()).thenReturn(owner);

        CustomerCreateRequest request = new CustomerCreateRequest();
        request.email = "customer-security-test@example.com";
        request.firstName = "Test";
        UserEntity created = userService.createCustomer(request);

        assertEquals(UserStatus.ACTIVE, created.status);
        assertEquals(1, created.roles.size());
        assertEquals(UserRole.CUSTOMER, created.roles.iterator().next());
        assertEquals(8123L, created.ownerId);
        assertNull(created.keycloakId);
        assertNotNull(created.customerNumber);
        assertTrue(created.customerNumber.matches("KD-\\d{6}-\\d{4}"));
    }

    @Test
    @TestTransaction
    void companyCreationRequiresLegalForm() {
        CustomerCreateRequest request = new CustomerCreateRequest();
        request.email = "missing-legal-form@example.com";
        request.companyName = "Musterbau";
        request.legalForm = " ";
        assertThrows(BadRequestException.class, () -> userService.createCustomer(request));
    }

    @Test
    @TestTransaction
    void companyMetadataCanBeCreatedUpdatedAndCleared() {
        UserEntity owner = new UserEntity();
        owner.id = 8124L;
        when(currentUserService.syncUserWithDatabase()).thenReturn(owner);
        CustomerCreateRequest request = new CustomerCreateRequest();
        request.email = "company-metadata-test@example.com";
        request.companyName = "Musterbau";
        request.legalForm = "GmbH";
        request.vatId = "DE123456789";
        request.tradeRegisterNumber = "HRB 5674";
        UserEntity customer = userService.createCustomer(request);
        String customerNumber = customer.customerNumber;
        assertNotNull(customerNumber);
        var response = de.werkmundo.user.api.UserMapper.toCustomerResponse(customer);
        assertEquals("GmbH", response.legalForm);
        assertEquals("DE123456789", response.vatId);
        assertEquals("HRB 5674", response.tradeRegisterNumber);
        assertEquals(customerNumber, response.customerNumber);
        CustomerUpdateRequest update = new CustomerUpdateRequest();
        update.legalForm = "AG";
        update.vatId = "DE987654321";
        update.tradeRegisterNumber = "HRB 1234";
        var updated = de.werkmundo.user.api.UserMapper.toCustomerResponse(userService.updateCustomer(customer.id, update));
        assertEquals("AG", updated.legalForm);
        assertEquals("DE987654321", updated.vatId);
        assertEquals("HRB 1234", updated.tradeRegisterNumber);
        assertEquals(customerNumber, updated.customerNumber);
        update.companyName = "";
        update.legalForm = "";
        update.vatId = "";
        update.tradeRegisterNumber = "";
        var cleared = de.werkmundo.user.api.UserMapper.toCustomerResponse(userService.updateCustomer(customer.id, update));
        assertEquals("", cleared.legalForm);
        assertEquals("", cleared.vatId);
        assertEquals("", cleared.tradeRegisterNumber);
    }

    @Test
    @TestTransaction
    void foreignCustomerCannotBeReadUpdatedOrDeleted() {
        UserEntity customer = new UserEntity();
        customer.email = "foreign-customer-security-test@example.com";
        customer.roles.add(UserRole.CUSTOMER);
        customer.ownerId = 111L;
        customer.persist();

        UserEntity otherOwner = new UserEntity();
        otherOwner.id = 222L;
        when(currentUserService.syncUserWithDatabase()).thenReturn(otherOwner);

        assertThrows(NotFoundException.class, () -> userService.getCustomerById(customer.id));
        assertThrows(
                NotFoundException.class,
                () -> userService.updateCustomer(customer.id, new CustomerUpdateRequest())
        );
        assertThrows(NotFoundException.class, () -> userService.deleteCustomer(customer.id));
    }

    @Test
    @TestTransaction
    void listCustomersReturnsOnlyOwnCustomersAsEntities() {
        UserEntity own = new UserEntity();
        own.email = "own-customer-list-test@example.com";
        own.roles.add(UserRole.CUSTOMER);
        own.ownerId = 333L;
        own.persist();

        UserEntity foreign = new UserEntity();
        foreign.email = "foreign-customer-list-test@example.com";
        foreign.roles.add(UserRole.CUSTOMER);
        foreign.ownerId = 444L;
        foreign.persist();

        UserEntity owner = new UserEntity();
        owner.id = 333L;
        when(currentUserService.syncUserWithDatabase()).thenReturn(owner);

        java.util.List<UserEntity> customers = userService.listCustomers();

        assertEquals(1, customers.size());
        UserEntity listed = customers.get(0);
        assertEquals(own.id, listed.id);
        assertTrue(listed.customerNumber.matches("KD-\\d{6}-\\d{4}"));
    }

    @Test
    @TestTransaction
    void readingLegacyCustomerAssignsAndRetainsCustomerNumber() {
        UserEntity customer = new UserEntity();
        customer.email = "legacy-customer-number-test@example.com";
        customer.roles.add(UserRole.CUSTOMER);
        customer.ownerId = 555L;
        customer.persist();

        UserEntity owner = new UserEntity();
        owner.id = 555L;
        when(currentUserService.syncUserWithDatabase()).thenReturn(owner);

        UserEntity loaded = userService.getCustomerById(customer.id);
        String customerNumber = loaded.customerNumber;

        assertTrue(customerNumber.matches("KD-\\d{6}-\\d{4}"));
        assertEquals(customerNumber, userService.getCustomerById(customer.id).customerNumber);
    }
}
