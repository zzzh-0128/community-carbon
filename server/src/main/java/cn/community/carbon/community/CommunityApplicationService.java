package cn.community.carbon.community;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class CommunityApplicationService {
    private final JdbcTemplate db;
    private final cn.community.carbon.audit.AuditService audit;
    private static final String APPLICATIONS = """
        SELECT a.id,a.name,a.description,a.contact,a.status,a.reason,a.submitted_at AS createdAt,
               u.display_name AS displayName
        FROM community_application a JOIN carbon_account u ON a.applicant_id=u.id
        """;

    public CommunityApplicationService(JdbcTemplate db,cn.community.carbon.audit.AuditService audit) { this.audit=audit; this.db = db; }

    public void requireAdmin(long actor, long community) {
        if(db.queryForList("SELECT id FROM carbon_account WHERE id=? AND deleted_at IS NULL",Long.class,actor).isEmpty())throw new ResponseStatusException(UNAUTHORIZED);
        if (db.queryForList("SELECT 1 FROM community_admin WHERE account_id=? AND community_id=?", actor, community).isEmpty())
            throw new ResponseStatusException(FORBIDDEN);
    }

    private void requirePlatform(long actor) {
        if (db.queryForList("SELECT 1 FROM carbon_account WHERE id=? AND role='PLATFORM_ADMIN'", actor).isEmpty())
            throw new ResponseStatusException(FORBIDDEN);
    }

    public List<Map<String,Object>> communities() {
        return db.queryForList("SELECT id,name,description FROM community ORDER BY name,id");
    }

    public List<Map<String,Object>> managed(long actor) {
        return db.queryForList("""
            SELECT c.id,c.name FROM community c JOIN community_admin a ON a.community_id=c.id
            WHERE a.account_id=? ORDER BY c.name,c.id
            """, actor);
    }

    public List<Map<String,Object>> mine(long actor) {
        return db.queryForList(APPLICATIONS + " WHERE a.applicant_id=? ORDER BY a.id DESC", actor);
    }

    public List<Map<String,Object>> applications(long actor) {
        requirePlatform(actor);
        return db.queryForList(APPLICATIONS + " ORDER BY a.id DESC");
    }

    @Transactional
    public long apply(long actor, String name, String description, String contact) {
        cn.community.carbon.account.ActiveAccounts.lock(db,actor);
        db.update("INSERT INTO community_application(applicant_id,name,description,contact) VALUES(?,?,?,?)",
                actor, name.strip(), description.strip(), contact.strip());
        long id=lastId();audit.record(actor,null,"COMMUNITY_APPLY","COMMUNITY_APPLICATION",id,"申请入驻");return id;
    }

    @Transactional
    public Map<String,Long> decide(long actor, long application, boolean approved, String reason) {
        requirePlatform(actor);
        var applicants=db.queryForList("SELECT applicant_id FROM community_application WHERE id=?",Long.class,application);
        if(applicants.isEmpty())throw new ResponseStatusException(NOT_FOUND);
        cn.community.carbon.account.ActiveAccounts.lock(db,applicants.getFirst());
        var rows = db.queryForList("SELECT status,applicant_id FROM community_application WHERE id=? FOR UPDATE", application);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        if (!"PENDING".equals(rows.getFirst().get("status"))) throw new ResponseStatusException(CONFLICT);
        db.update("UPDATE community_application SET status=?,reason=?,reviewer_id=?,decided_at=CURRENT_TIMESTAMP WHERE id=?",
                approved ? "APPROVED" : "REJECTED", reason, actor, application);
        if (!approved) {audit.record(actor,null,"COMMUNITY_REJECT","COMMUNITY_APPLICATION",application,reason);return Map.of("id", application);}
        db.update("""
            INSERT INTO community(application_id,name,description,contact,owner_id)
            SELECT id,name,description,contact,applicant_id FROM community_application WHERE id=?
            """, application);
        long community = lastId();
        db.update("INSERT INTO community_admin(community_id,account_id) VALUES(?,?)", community, rows.getFirst().get("applicant_id"));
        audit.record(actor,community,"COMMUNITY_APPROVE","COMMUNITY_APPLICATION",application,reason);return Map.of("id", application, "communityId", community);
    }

    private long lastId() { return db.queryForObject("SELECT LAST_INSERT_ID()", Long.class); }
}




