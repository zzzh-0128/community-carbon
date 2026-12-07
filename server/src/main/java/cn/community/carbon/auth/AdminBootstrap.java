package cn.community.carbon.auth;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
class AdminBootstrap implements ApplicationRunner {
    private final AccountService accounts;
    private final Environment environment;

    AdminBootstrap(AccountService accounts, Environment environment) {
        this.accounts = accounts;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        String username = environment.getProperty("CARBON_ADMIN_USERNAME", "");
        String password = environment.getProperty("CARBON_ADMIN_PASSWORD", "");
        if (username.isEmpty() && password.isEmpty()) return;
        if (username.isBlank() || password.isBlank()) {
            throw new IllegalStateException("Both bootstrap credentials are required");
        }
        accounts.bootstrapAdmin(username, password);
    }
}
