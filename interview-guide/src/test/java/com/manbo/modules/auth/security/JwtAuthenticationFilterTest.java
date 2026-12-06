package com.manbo.modules.auth.security;

import com.manbo.modules.auth.model.UserRole;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("JWT 认证过滤器边界测试")
class JwtAuthenticationFilterTest {

    private JwtTokenService tokenService;
    private JwtAuthenticationFilter filter;
    private String validToken;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        SecurityProperties properties = new SecurityProperties();
        properties.setJwtSecret("0123456789abcdef0123456789abcdef");
        properties.setJwtExpirationSeconds(3600);
        tokenService = new JwtTokenService(properties, JsonMapper.builder().build());
        filter = new JwtAuthenticationFilter(tokenService);
        validToken = tokenService.issueToken(new AuthenticatedUser(42L, "alice", UserRole.USER));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("普通 HTTP 接口通过 Authorization Bearer Header 应认证成功")
    void shouldAuthenticateHttpRequestWithBearerHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/ai/providers");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + validToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(new AuthenticatedUser(42L, "alice", UserRole.USER));
        verify(chain).doFilter(request, response);
    }

    @Test
    @DisplayName("普通 HTTP 接口不得接受 query param ?token= 认证，防止令牌泄露进访问日志")
    void shouldIgnoreQueryTokenForNonWebSocketRequests() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/ai/providers");
        request.setParameter("token", validToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    @DisplayName("WebSocket 握手路径 /ws/** 应允许通过 query param ?token= 完成认证")
    void shouldAllowQueryTokenForWebSocketHandshake() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ws/voice-interview/1001");
        request.setParameter("token", validToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(new AuthenticatedUser(42L, "alice", UserRole.USER));
        verify(chain).doFilter(request, response);
    }
}
