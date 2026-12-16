package com.snoak.py.spring;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"snoak.python.web.enabled=true", "snoak.python.max-steps=100000"})
@AutoConfigureMockMvc
@Import(PythonSpringIntegrationTest.Pricing.class)
class PythonSpringIntegrationTest {
    @SpringBootApplication
    static class App {}

    @Service
    static class Pricing {
        @PythonFunction("price_with_tax")
        public double priceWithTax(double net, int percent) { return net * (100 + percent) / 100; }
    }

    @Autowired MockMvc mvc;

    private org.springframework.test.web.servlet.ResultActions run(String json) throws Exception {
        return mvc.perform(post("/python/run").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void beanMethodsAreCallableFromScripts() throws Exception {
        run("{\"source\":\"print(price_with_tax(amount, 10))\",\"variables\":{\"amount\":100}}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.output").value("110.0\n"));
    }

    @Test
    void limitsMapToHttpStatus() throws Exception {
        run("{\"source\":\"while True:\\n    pass\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("LimitError")));
        run("{\"source\":\"x = = 1\"}").andExpect(status().isBadRequest());
    }

    @org.junit.jupiter.api.Nested
    @SpringBootTest(properties = {"snoak.python.web.enabled=true", "snoak.python.web.api-key=s3cret"})
    @AutoConfigureMockMvc
    class ApiKey {
        @Autowired MockMvc m;

        private org.springframework.test.web.servlet.ResultActions call(String key) throws Exception {
            var rb = post("/python/run").contentType(MediaType.APPLICATION_JSON).content("{\"source\":\"print(1)\"}");
            if (key != null) rb = rb.header("X-Snoak-Key", key);
            return m.perform(rb);
        }

        @Test
        void requiresMatchingKey() throws Exception {
            call(null).andExpect(status().isUnauthorized());
            call("wrong").andExpect(status().isUnauthorized());
            call("s3cret").andExpect(status().isOk());
        }
    }

    @org.junit.jupiter.api.Nested
    @SpringBootTest(properties = {"snoak.python.web.enabled=true", "snoak.python.web.max-body-bytes=200"})
    @AutoConfigureMockMvc
    class BodyLimit {
        @Autowired MockMvc m;

        @Test
        void oversizedBodyIs413AndResponsesCarrySecurityHeaders() throws Exception {
            String big = "{\"source\":\"print(1)\",\"variables\":{\"x\":\"" + "a".repeat(500) + "\"}}";
            m.perform(post("/python/run").contentType(MediaType.APPLICATION_JSON).content(big))
                    .andExpect(status().isPayloadTooLarge());
            m.perform(post("/python/run").contentType(MediaType.APPLICATION_JSON).content("{\"source\":\"print(1)\"}"))
                    .andExpect(status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                            .string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                            .string("X-Frame-Options", "DENY"));
        }
    }

    @org.junit.jupiter.api.Nested
    @SpringBootTest(properties = {"snoak.python.web.enabled=true", "snoak.python.security.max-strikes=2",
            "snoak.python.security.max-requests-per-minute=50"})
    @AutoConfigureMockMvc
    class Ips {
        @Autowired MockMvc m;

        @Test
        void vaccineRejectsThenBansRepeatOffender() throws Exception {
            String evil = "{\"source\":\"__import__('os')\"}";
            for (int i = 0; i < 2; i++) {
                m.perform(post("/python/run").contentType(MediaType.APPLICATION_JSON).content(evil))
                        .andExpect(status().isBadRequest());
            }
            m.perform(post("/python/run").contentType(MediaType.APPLICATION_JSON).content("{\"source\":\"print(1)\"}"))
                    .andExpect(status().isForbidden());
        }
    }
}
