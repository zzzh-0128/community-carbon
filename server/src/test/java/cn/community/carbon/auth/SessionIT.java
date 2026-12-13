package cn.community.carbon.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
@AutoConfigureMockMvc(printOnlyOnFailure = false, print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
class SessionIT {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired AccountService accounts;

    @Test
    void residentCanRegisterLoginEditProfileAndRevokeSession(CapturedOutput logs) throws Exception {
        String name = "u" + UUID.randomUUID().toString().replace("-", "");
        String password = UUID.randomUUID().toString();
        String credentials = json.writeValueAsString(Map.of("username", name, "password", password, "role", "PLATFORM_ADMIN"));
        mvc.perform(post("/api/accounts").contentType(MediaType.APPLICATION_JSON).content(credentials))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.role").value("RESIDENT"))
            .andExpect(jsonPath("$.password").doesNotExist());
        String hash = db.queryForObject("SELECT password_hash FROM carbon_account WHERE username = ?", String.class, name);
        assertThat(new BCryptPasswordEncoder().matches(password, hash)).isTrue();
        assertThat(hash).doesNotContain(password);
        mvc.perform(post("/api/accounts").contentType(MediaType.APPLICATION_JSON).content(credentials))
            .andExpect(status().isConflict());
        mvc.perform(post("/api/sessions").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("username", name, "password", "incorrect123"))))
            .andExpect(status().isUnauthorized());
        var login = mvc.perform(post("/api/sessions").contentType(MediaType.APPLICATION_JSON).content(credentials))
            .andExpect(status().isOk()).andExpect(jsonPath("$.token").isString()).andReturn();
        String bearer = "Bearer " + json.readTree(login.getResponse().getContentAsByteArray()).get("token").asText();
        mvc.perform(get("/api/me").header("Authorization", bearer))
            .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(name));
        mvc.perform(patch("/api/me").header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
            .content("{\"displayName\":\"邻里居民\",\"role\":\"PLATFORM_ADMIN\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("邻里居民"))
            .andExpect(jsonPath("$.role").value("RESIDENT"));
        mvc.perform(delete("/api/sessions/current").header("Authorization", bearer)).andExpect(status().isNoContent());
        mvc.perform(get("/api/me").header("Authorization", bearer)).andExpect(status().isUnauthorized());
        assertThat(logs.getAll()).doesNotContain(password, bearer.substring("Bearer ".length()));
    }

    @Test
    void repeatedBootstrapKeepsAdminAndCannotPromoteRegisteredResident() {
        String username = "a" + UUID.randomUUID().toString().replace("-", "");
        String password = UUID.randomUUID().toString();
        accounts.bootstrapAdmin(username, password);
        accounts.bootstrapAdmin(username, password);
        assertThat(accounts.profile(accounts.authenticate(username, password)).role()).isEqualTo("PLATFORM_ADMIN");
        var resident = accounts.register(username + "r", password);
        assertThatThrownBy(() -> accounts.bootstrapAdmin(resident.username(), password))
            .isInstanceOf(IllegalStateException.class);
        assertThat(accounts.profile(resident.id()).role()).isEqualTo("RESIDENT");
    }

    @Test
    void validationErrorsKeepPasswordsOutOfLogs(CapturedOutput logs) throws Exception {
        String password = UUID.randomUUID().toString().repeat(3);
        mvc.perform(post("/api/accounts").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("username", "validname", "password", password))))
            .andExpect(status().isBadRequest());
        assertThat(logs.getAll()).doesNotContain(password);
    }

    @Test
    void anonymousProfileAccessIsRejected() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void reportsHealthyDatabase() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }
}
