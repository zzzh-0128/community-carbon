package cn.community.carbon.membership;

import cn.community.carbon.community.CommunityApplicationService;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class MembershipService {
    private final JdbcTemplate db;
    private final cn.community.carbon.audit.AuditService audit;
    private final CommunityApplicationService communities;
    private final TransferService transfers;
    public MembershipService(JdbcTemplate db, CommunityApplicationService communities, TransferService transfers,cn.community.carbon.audit.AuditService audit) { this.audit=audit;
        this.db = db;
        this.communities = communities;
        this.transfers = transfers;
    }

    private void lockResident(long resident) {
        if (db.queryForList("SELECT account_id FROM resident_affiliation WHERE account_id=? FOR UPDATE", Long.class, resident).isEmpty())
            throw new ResponseStatusException(NOT_FOUND);
        cn.community.carbon.account.ActiveAccounts.require(db,resident);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> current(long actor) {
        var row = new LinkedHashMap<>(db.queryForMap("""
            SELECT m.community_id AS communityId,m.id AS membershipId,l.balance FROM resident_affiliation r
            LEFT JOIN membership m ON r.membership_id=m.id LEFT JOIN membership_ledger l ON m.id=l.membership_id
            WHERE r.account_id=?
            """, actor));
        row.put("pending", db.queryForList("SELECT id,community_id AS communityId,status,application_type AS applicationType FROM member_application WHERE pending_account=?", actor)
                .stream().findFirst().orElse(null));
        row.put("applications", db.queryForList("""
            SELECT a.id,a.community_id AS communityId,c.name AS communityName,a.status,a.reason,
              a.application_type AS applicationType,a.submitted_at AS createdAt
            FROM member_application a JOIN community c ON c.id=a.community_id WHERE a.account_id=? ORDER BY a.id DESC
            """, actor));
        return row;
    }

    @Transactional
    public long apply(long actor, long community) {
        lockResident(actor);
        if (db.queryForList("SELECT id FROM community WHERE id=?", community).isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        if (!db.queryForList("SELECT 1 FROM membership WHERE active_account=?", actor).isEmpty()) throw new ResponseStatusException(CONFLICT);
        db.update("INSERT INTO member_application(account_id,community_id) VALUES(?,?)", actor, community);
        long id=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);audit.record(actor,community,"MEMBER_APPLY","MEMBER_APPLICATION",id,"申请加入");return id;
    }

    @Transactional
    public void withdraw(long actor, long application) {
        lockResident(actor);
        var states = db.queryForList("SELECT status FROM member_application WHERE id=? AND account_id=? FOR UPDATE", String.class, application, actor);
        if (states.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        if (!states.getFirst().equals("PENDING")) throw new ResponseStatusException(CONFLICT);
        db.update("UPDATE member_application SET status='WITHDRAWN',decided_at=CURRENT_TIMESTAMP WHERE id=?", application);
        audit.record(actor,db.queryForObject("SELECT community_id FROM member_application WHERE id=?",Long.class,application),"MEMBER_WITHDRAW","MEMBER_APPLICATION",application,"撤回申请");
    }

    public List<Map<String,Object>> applications(long actor, long community) {
        communities.requireAdmin(actor, community);
        return db.queryForList("""
            SELECT a.id,u.display_name AS displayName,u.username,a.status,a.reason,a.submitted_at AS createdAt,a.application_type AS applicationType,c.name AS sourceCommunityName
            FROM member_application a JOIN carbon_account u ON u.id=a.account_id LEFT JOIN membership m ON m.id=a.source_membership_id LEFT JOIN community c ON c.id=m.community_id
            WHERE a.community_id=? ORDER BY a.id DESC
            """, community);
    }

    @Transactional
    public void decide(long actor, long community, long application, boolean approved, String reason) {
        communities.requireAdmin(actor, community);
        var residents = db.queryForList("SELECT account_id FROM member_application WHERE id=? AND community_id=?",Long.class,application,community);
        if (residents.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        long resident = residents.getFirst();
        lockResident(resident);
        var request=db.queryForMap("SELECT application_type,source_membership_id,status FROM member_application WHERE id=? FOR UPDATE",application);
        if (!"PENDING".equals(request.get("status"))) throw new ResponseStatusException(CONFLICT);
        if (approved && "TRANSFER".equals(request.get("application_type")))
            transfers.approve(resident,((Number)request.get("source_membership_id")).longValue(),community);
        int updated = db.update("""
            UPDATE member_application SET status=?,reason=?,reviewer_id=?,decided_at=CURRENT_TIMESTAMP
            WHERE id=? AND status='PENDING'
            """,approved ? "APPROVED" : "REJECTED",reason,actor,application);
        if (updated != 1) throw new ResponseStatusException(CONFLICT);
        audit.record(actor,community,approved?"MEMBER_APPROVE":"MEMBER_REJECT","MEMBER_APPLICATION",application,reason);if (!approved) return;
        db.update("INSERT INTO membership(account_id,community_id) VALUES(?,?)",resident,community);
        long membership = db.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
        db.update("INSERT INTO membership_ledger(membership_id) VALUES(?)",membership);
        db.update("UPDATE resident_affiliation SET membership_id=? WHERE account_id=?",membership,resident);
    }

    public List<Map<String,Object>> members(long actor, long community) {
        communities.requireAdmin(actor, community);
        return db.queryForList("""
            SELECT u.id,u.username,u.display_name AS displayName,(a.account_id IS NOT NULL) AS administrator,
                   (c.owner_id=u.id) AS owner FROM community c JOIN carbon_account u
              ON u.id=c.owner_id OR EXISTS(SELECT 1 FROM membership m WHERE m.community_id=c.id AND m.active_account=u.id)
            LEFT JOIN community_admin a ON a.community_id=c.id AND a.account_id=u.id
            WHERE c.id=? ORDER BY u.id
            """,community);
    }

    @Transactional
    public void setAdmin(long actor, long community, long resident, boolean enabled) {
        communities.requireAdmin(actor, community);
        lockResident(resident);
        var owners = db.queryForList("SELECT owner_id FROM community WHERE id=? FOR UPDATE", Long.class, community);
        if (owners.isEmpty()) throw new ResponseStatusException(FORBIDDEN);
        if (db.queryForList("SELECT 1 FROM community_admin WHERE account_id=? AND community_id=? FOR SHARE",actor,community).isEmpty())
            throw new ResponseStatusException(FORBIDDEN);
        if (resident == owners.getFirst()) throw new ResponseStatusException(CONFLICT);
        lockResidentIfMember(community, resident);audit.record(actor,community,enabled?"ADMIN_GRANT":"ADMIN_REVOKE","ACCOUNT",resident,"维护社区角色");
        if (enabled) {
            db.update("INSERT INTO community_admin(community_id,account_id) VALUES(?,?) ON DUPLICATE KEY UPDATE account_id=account_id",community,resident);
        } else {
            db.update("DELETE FROM community_admin WHERE community_id=? AND account_id=?",community,resident);
        }
    }

    private void lockResidentIfMember(long community, long resident) {
        if (db.queryForList("SELECT id FROM membership WHERE community_id=? AND active_account=? FOR UPDATE",community,resident).isEmpty())
            throw new ResponseStatusException(NOT_FOUND);
    }
}







