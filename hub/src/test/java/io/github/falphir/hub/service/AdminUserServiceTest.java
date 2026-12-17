package io.github.falphir.hub.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import io.github.falphir.hub.TestRoles;
import io.github.falphir.hub.entity.AdminUser;

@SpringBootTest
@Transactional
class AdminUserServiceTest {

    @Autowired
    private AdminUserService service;

    @Test
    void refusesToLoseTheLastOwnerWhoCanSignIn() {
        AdminUser dave = service.create("dave", "dave-password", TestRoles.OWNER);
        // Remove every other admin (the seeded one plus any in the dev database); rolled back after the test
        service.list().stream()
                .filter(a -> !a.getId().equals(dave.getId()))
                .forEach(a -> service.delete(a.getId()));

        service.create("erin", "erin-password", null); // an admin, but not an Owner
        AdminUser frank = service.create("frank", "frank-password", TestRoles.OWNER);
        service.update(frank.getId(), new AdminUserService.Patch(null, false, null, null)); // an Owner, but locked out

        assertThatThrownBy(() -> service.delete(dave.getId())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.update(dave.getId(), new AdminUserService.Patch(null, false, null, null)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.update(dave.getId(), new AdminUserService.Patch(null, null, List.of(), null)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(dave.isOwner()).isTrue();
        assertThat(dave.isEnabled()).isTrue();
    }
}
