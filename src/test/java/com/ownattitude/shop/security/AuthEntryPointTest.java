package com.ownattitude.shop.security;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class AuthEntryPointTest {
    private final AuthEntryPoint entryPoint = new AuthEntryPoint(JsonMapper.builder().build());

    @Test
    void writes401WithJsonBody() throws Exception {
        var req = new MockHttpServletRequest();
        var res = new MockHttpServletResponse();

        entryPoint.commence(req, res, new BadCredentialsException("secret details"));

        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getContentType()).isEqualTo("application/json");

        String body = res.getContentAsString();
        assertThat(JsonPath.<String>read(body, "$.message")).isEqualTo("Authentication required");
        assertThat(JsonPath.<String>read(body, "$.data")).isNull();
        assertThat(body).doesNotContain("secret details");
    }
}
