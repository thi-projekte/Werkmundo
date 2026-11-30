package de.werkmundo.user;

import de.werkmundo.user.api.dto.CustomerCreateRequest;
import de.werkmundo.user.api.dto.CustomerUpdateRequest;
import io.quarkus.test.InjectMock;
import io.quarkus.test.TestTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    }
}
