package com.isandt.backend.service;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.isandt.backend.entity.PasswordToken.TokenPurpose;
import com.isandt.backend.entity.PasswordToken;
import com.isandt.backend.entity.Student;
import com.isandt.backend.exception.ApiExceptionHandler.ConflictException;
import com.isandt.backend.repo.Repositories.PasswordTokenRepository;
import com.isandt.backend.service.AuthServices.PasswordTokenService;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PasswordTokenServiceTest {

	@Mock
	private PasswordTokenRepository tokens;

	private PasswordTokenService passwordTokenService;

	@BeforeEach
	void setUp() {
		passwordTokenService = new PasswordTokenService(tokens, Clock.systemUTC());
	}

	@Test
	void unknownTokensAreRejected() {
		when(tokens.findByTokenHash(PasswordTokenService.hash("made-up"))).thenReturn(Optional.empty());

		assertThatThrownBy(() -> passwordTokenService.redeem("made-up")).isInstanceOf(ConflictException.class);
	}

	@Test
	void expiredTokensAreRejected() {
		Student user = new Student("sam@example.com", "Sam", "Student", "2001", null);
		PasswordToken expired = new PasswordToken(user, PasswordTokenService.hash("old"), TokenPurpose.SET_PASSWORD,
				Instant.now().minusSeconds(3600), Instant.now().minusSeconds(60));
		when(tokens.findByTokenHash(PasswordTokenService.hash("old"))).thenReturn(Optional.of(expired));

		assertThatThrownBy(() -> passwordTokenService.redeem("old")).isInstanceOf(ConflictException.class);
	}

}
