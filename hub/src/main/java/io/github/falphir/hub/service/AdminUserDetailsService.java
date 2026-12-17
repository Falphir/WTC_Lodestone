package io.github.falphir.hub.service;

import java.util.List;
import java.util.stream.Stream;

import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import io.github.falphir.hub.entity.AdminUser;
import io.github.falphir.hub.entity.Permission;
import io.github.falphir.hub.repository.AdminUserRepository;

/**
 * An admin account as Spring Security sees it: ROLE_ADMIN, which opens the admin API at all, plus one
 * authority per permission it has. Read for every request, token or password, so a change to an
 * account or a role applies at once.
 */
@Service
public class AdminUserDetailsService implements UserDetailsService {

    private final AdminUserRepository repository;

    public AdminUserDetailsService(AdminUserRepository repository) {
        this.repository = repository;
    }

    @Override
    public UserDetails loadUserByUsername(String username) {
        AdminUser admin = repository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("Unknown admin '" + username + "'"));
        List<String> authorities = Stream.concat(Stream.of("ROLE_ADMIN"),
                admin.effectivePermissions().stream().map(Permission::key)).toList();
        return User.withUsername(admin.getUsername())
                .password(admin.getPasswordHash())
                .disabled(!admin.isEnabled())
                .authorities(AuthorityUtils.createAuthorityList(authorities))
                .build();
    }
}
