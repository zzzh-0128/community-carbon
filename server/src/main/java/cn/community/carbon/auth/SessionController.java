package cn.community.carbon.auth;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class SessionController {
    record Credentials(@NotBlank @Pattern(regexp = "[a-zA-Z0-9_.-]{3,64}") String username,
                       @NotBlank @Size(max = 72) String password) {}
    record ProfileEdit(@NotBlank @Size(max = 64) String displayName) {}
    record Session(String token) {}

    private final AccountService accounts;

    public SessionController(AccountService accounts) {
        this.accounts = accounts;
    }

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountService.Profile register(@Valid @RequestBody Credentials request) {
        return accounts.register(request.username(), request.password());
    }

    @PostMapping("/sessions")
    public Session login(@Valid @RequestBody Credentials request) {
        StpUtil.login(accounts.authenticate(request.username(), request.password()));
        return new Session(StpUtil.getTokenValue());
    }

    @DeleteMapping("/sessions/current")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout() {
        StpUtil.checkLogin();
        StpUtil.logout();
    }

    @GetMapping("/me")
    public AccountService.Profile profile() {
        return accounts.profile(StpUtil.getLoginIdAsLong());
    }

    @PatchMapping("/me")
    public AccountService.Profile edit(@Valid @RequestBody ProfileEdit request) {
        return accounts.updateDisplayName(StpUtil.getLoginIdAsLong(), request.displayName());
    }
}
