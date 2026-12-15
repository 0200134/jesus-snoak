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
}
