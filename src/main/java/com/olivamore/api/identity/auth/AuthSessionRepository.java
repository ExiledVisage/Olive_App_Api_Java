package com.olivamore.api.identity.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

interface AuthSessionRepository extends JpaRepository<AuthSession, UUID> {

	Optional<AuthSession> findByIdAndUserIdAndRevokedAtIsNull(UUID id, long userId);

}
