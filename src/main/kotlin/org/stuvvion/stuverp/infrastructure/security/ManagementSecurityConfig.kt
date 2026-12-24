package org.stuvvion.stuverp.infrastructure.security

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.convert.converter.Converter
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity
import org.springframework.security.config.web.server.ServerHttpSecurity
import org.springframework.security.core.GrantedAuthority
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.security.web.server.SecurityWebFilterChain
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.reactive.CorsConfigurationSource
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource
import reactor.core.publisher.Mono

/**
 * El ERP NO autentica: no hay login, registro, refresh, OTP, reset de contraseña, OAuth2 login ni emisión de JWT.
 * Solo valida tokens de STUVVION Management por JWKS (RS256). El tenant sale del claim `org_id`
 * (ver TenantResolverFilter); jamás de una cabecera del cliente.
 * ESTADO: escrito, NO compilado. Contrato: docs de Management (AUTHENTICATION.md, CUSTOMER_AUTH.md).
 */
@Configuration
@EnableWebFluxSecurity
class ManagementSecurityConfig(
    @Value("\${app.management.jwks-uri}") private val jwksUri: String,
    @Value("\${app.management.audience:stuvvion-management}") private val audience: String,
    @Value("\${app.management.allowed-issuers:stuvvion-management-tenant}") private val allowedIssuers: List<String>,
    @Value("\${app.cors.allowed-origins:}") private val corsOrigins: List<String>,
) {

    @Bean
    fun springSecurityFilterChain(http: ServerHttpSecurity): SecurityWebFilterChain = http
        .csrf { it.disable() } // sin cookies de sesión: solo Bearer
        .cors { it.configurationSource(corsConfigurationSource()) }
        .authorizeExchange { ex ->
            ex.pathMatchers("/openapi/**", "/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                .pathMatchers("/actuator/**").denyAll()
                // Portal de empleo: público a propósito; el tenant sale del subdominio y las defensas viven en el controlador.
                .pathMatchers("/api/v1/public/jobs/**").permitAll()
                // Operaciones de plataforma las hace Management, no este servicio.
                .pathMatchers("/api/v1/admin/**").denyAll()
                .anyExchange().authenticated()
        }
        .oauth2ResourceServer { rs -> rs.jwt { it.jwtAuthenticationConverter(authConverter()) } }
        .httpBasic { it.disable() }
        .formLogin { it.disable() }
        .build()

    @Bean
    fun jwtDecoder(): ReactiveJwtDecoder {
        val decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwksUri).build()
        val issuer = OAuth2TokenValidator<Jwt> { jwt ->
            // Management emite `iss` como texto plano: `jwt.issuer` exige una URL y lanzaría una excepción con todos sus tokens.
            if (jwt.getClaimAsString("iss") in allowedIssuers) OAuth2TokenValidatorResult.success()
            else OAuth2TokenValidatorResult.failure(OAuth2Error("invalid_token", "issuer no permitido", null))
        }
        val aud = OAuth2TokenValidator<Jwt> { jwt ->
            if (jwt.audience?.contains(audience) == true) OAuth2TokenValidatorResult.success()
            else OAuth2TokenValidatorResult.failure(OAuth2Error("invalid_token", "audience inválida", null))
        }
        decoder.setJwtValidator(DelegatingOAuth2TokenValidator(JwtValidators.createDefault(), issuer, aud))
        return decoder
    }

    /** scopes del token -> SCOPE_x ; claim `role` -> ROLE_x. Los permisos finos del ERP se reconciliarán con Management (docs/ERP-SEPARACION). */
    private fun authConverter(): Converter<Jwt, Mono<AbstractAuthenticationToken>> = Converter { jwt ->
        val scopes = (jwt.getClaimAsString("scope")?.split(' ') ?: emptyList()).filter { it.isNotBlank() }
            .map { SimpleGrantedAuthority("SCOPE_$it") }
        val role = jwt.getClaimAsString("role")?.let { listOf(SimpleGrantedAuthority("ROLE_$it")) } ?: emptyList()
        val authorities: Collection<GrantedAuthority> = scopes + role
        Mono.just(JwtAuthenticationToken(jwt, authorities, jwt.subject.orEmpty()))
    }

    @Bean
    fun corsConfigurationSource(): CorsConfigurationSource {
        val cfg = CorsConfiguration().apply {
            // Orígenes explícitos por configuración. Nunca "*" con credenciales (el repo original lo hacía).
            allowedOrigins = corsOrigins.filter { it.isNotBlank() }
            allowedMethods = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
            allowedHeaders = listOf("Authorization", "Content-Type", "Idempotency-Key", "X-Correlation-Id", "X-Legal-Entity")
            allowCredentials = false
        }
        return UrlBasedCorsConfigurationSource().apply { registerCorsConfiguration("/**", cfg) }
    }
}
