package com.convocapro.user;

import org.junit.jupiter.api.Test;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WebOriginTest extends AccountMvcSupport {
    @Test
    void permitsTheWebFrontendAndRejectsUnrelatedDomains() throws Exception {
        String web = "https://convoca-frontend-production.up.railway.app";
        mvc.perform(options("/api/users/1").header("Origin", web)
                .header("Access-Control-Request-Method", "PUT")
                .header("Access-Control-Request-Headers", "authorization,content-type"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(header().string("Access-Control-Allow-Origin", web));
        mvc.perform(options("/api/users/1").header("Origin", web + ".example.invalid")
                .header("Access-Control-Request-Method", "PUT"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
