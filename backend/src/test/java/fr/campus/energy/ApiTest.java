package fr.campus.energy;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(Api.class)
class ApiTest {
    @Autowired MockMvc http;
    @MockitoBean Supervisor supervisor;
    @MockitoBean EnergyStore store;
    @MockitoBean Clock clock;

    @Test
    void rejectsMalformedControls() throws Exception {
        http.perform(put("/api/rooms/11").contentType("application/json")
                .content("""
                        {"mode":"AUTO","light":true,"ac":false}
                        """)).andExpect(status().isNotFound());
        http.perform(put("/api/rooms/1").contentType("application/json")
                .content("""
                        {"mode":"MANUAL","light":true}
                        """)).andExpect(status().isBadRequest());
        http.perform(put("/api/settings").contentType("application/json")
                .content("""
                        {"vacancySeconds":-1,"temperatureC":25,"minLux":300,"peakW":8000}
                        """)).andExpect(status().isBadRequest());
        http.perform(get("/api/history?hours=9999")).andExpect(status().isBadRequest());
        verifyNoInteractions(supervisor, store);
    }

    @Test
    void acceptsInclusiveLimits() throws Exception {
        http.perform(put("/api/settings").contentType("application/json")
                .content("""
                        {"vacancySeconds":0,"temperatureC":30,"minLux":50,"peakW":20000}
                        """)).andExpect(status().isNoContent());
    }
}
