package cn.community.carbon.auth;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService {
    public record Profile(long id, String username, String displayName, String role) {}
    private record LoginAccount(long id, String passwordHash) {}

    private final JdbcTemplate db;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
    private final String absentAccountHash = encoder.encode(java.util.UUID.randomUUID().toString());

    public AccountService(JdbcTemplate db) {
        this.db = db;
    }

    @org.springframework.transaction.annotation.Transactional
    public Profile register(String username, String password) {
        create(username, password, "RESIDENT");
        return profileByUsername(username).orElseThrow();
    }

    @org.springframework.transaction.annotation.Transactional
    public void bootstrapAdmin(String username, String password) {
        if (!username.matches("[a-zA-Z0-9_.-]{3,64}")) {
            throw new IllegalStateException("Invalid bootstrap username");
        }
        validateNewPassword(password);
        Optional<Profile> current = profileByUsername(username);
        if (current.isEmpty()) {
            try {
                create(username, password, "PLATFORM_ADMIN");
                return;
            } catch (ResponseStatusException ex) {
                if (ex.getStatusCode() != HttpStatus.CONFLICT) throw ex;
                current = profileByUsername(username);
            }
        }
        if (current.isEmpty() || !current.get().role().equals("PLATFORM_ADMIN")) {
            throw new IllegalStateException("Bootstrap username already belongs to another role");
        }
    }

    private void create(String username, String password, String role) {
        validateNewPassword(password);
        String hash = encoder.encode(password);
        try {
            db.update("INSERT INTO carbon_account (username, password_hash, display_name, role) VALUES (?, ?, ?, ?)",
                username, hash, username, role);
            db.update("INSERT INTO resident_affiliation(account_id) SELECT id FROM carbon_account WHERE username=?", username);
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
        }
    }

    private void validateNewPassword(String password) {
        if (password == null || password.isBlank() || password.length() < 8 ||
                password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid password length");
        }
    }

    public long authenticate(String username, String password) {
        var accounts = db.query("SELECT id, password_hash FROM carbon_account WHERE username = ? AND deleted_at IS NULL",
            (rs, row) -> new LoginAccount(rs.getLong(1), rs.getString(2)), username);
        String hash = accounts.isEmpty() ? absentAccountHash : accounts.getFirst().passwordHash();
        if (password.getBytes(StandardCharsets.UTF_8).length > 72 || !encoder.matches(password, hash) || accounts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }
        return accounts.getFirst().id();
    }

    private static final String PROFILE_COLUMNS = "SELECT id, username, display_name, role FROM carbon_account";

    private static Profile mapProfile(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Profile(rs.getLong("id"), rs.getString("username"), rs.getString("display_name"), rs.getString("role"));
    }

    private Optional<Profile> profileByUsername(String username) {
        return db.query(PROFILE_COLUMNS + " WHERE username = ?", AccountService::mapProfile, username).stream().findFirst();
    }

    public Profile profile(long id) {
        return db.query(PROFILE_COLUMNS + " WHERE id = ? AND deleted_at IS NULL", AccountService::mapProfile, id).stream()
            .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    @org.springframework.transaction.annotation.Transactional
    public Profile updateDisplayName(long id, String name) {
        cn.community.carbon.account.ActiveAccounts.lock(db,id);
        db.update("UPDATE carbon_account SET display_name = ? WHERE id = ?", name.strip(), id);
        return profile(id);
    }

    public void verifyPassword(long id,String password) {
        var hashes=db.queryForList("SELECT password_hash FROM carbon_account WHERE id=? AND deleted_at IS NULL FOR SHARE",String.class,id);
        if(password==null || password.getBytes(StandardCharsets.UTF_8).length>72 || hashes.isEmpty() || !encoder.matches(password,hashes.getFirst()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"密码验证失败");
    }
    @org.springframework.transaction.annotation.Transactional
    public String login(String username,String password) {
        long id=authenticate(username,password);
        cn.community.carbon.account.ActiveAccounts.lock(db,id);
        verifyPassword(id,password);
        cn.dev33.satoken.stp.StpUtil.login(id);
        return cn.dev33.satoken.stp.StpUtil.getTokenValue();
    }
}
