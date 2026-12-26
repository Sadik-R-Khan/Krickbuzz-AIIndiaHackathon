package com.krikbuzz.common;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class InstanceHeaderFilterTest {

    @Test
    void setsInstanceHeaderOnApiRoutesOnly() throws Exception {
        InstanceHeaderFilter filter = new InstanceHeaderFilter("api-2");

        MockHttpServletRequest apiReq = new MockHttpServletRequest("GET", "/api/health");
        MockHttpServletResponse apiRes = new MockHttpServletResponse();
        filter.doFilter(apiReq, apiRes, new MockFilterChain());
        assertThat(apiRes.getHeader(InstanceHeaderFilter.HEADER_NAME)).isEqualTo("api-2");

        MockHttpServletRequest wsReq = new MockHttpServletRequest("GET", "/ws");
        MockHttpServletResponse wsRes = new MockHttpServletResponse();
        filter.doFilter(wsReq, wsRes, new MockFilterChain());
        assertThat(wsRes.getHeader(InstanceHeaderFilter.HEADER_NAME)).isNull();
    }
}
