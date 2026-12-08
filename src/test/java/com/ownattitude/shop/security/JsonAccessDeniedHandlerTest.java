package com.ownattitude.shop.security;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class JsonAccessDeniedHandlerTest {
    private final JsonAccessDeniedHandler deniedHandler =
        new JsonAccessDeniedHandler(JsonMapper.builder().build());


    @Test
    void writes403WithJsonBody() throws Exception {
        var req = new MockHttpServletRequest();
        var res = new MockHttpServletResponse();

        deniedHandler.handle(req, res, new AccessDeniedException("access denied - TEST"));

        assertThat(res.getStatus()).isEqualTo(403);
        assertThat(res.getContentType()).isEqualTo("application/json");

        String body = res.getContentAsString();
        assertThat(JsonPath.<String>read(body, "$.data")).isNull();
        assertThat(JsonPath.<String>read(body, "$.message")).isEqualTo("Access denied");

        assertThat(body).doesNotContain("access denied - TEST");
    }
}
