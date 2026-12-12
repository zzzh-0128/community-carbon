package cn.community.carbon.points;

import cn.community.carbon.community.CommunityApplicationService;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class LedgerService {
    private final JdbcTemplate db;
    private final cn.community.carbon.audit.AuditService audit;
    private final CommunityApplicationService communities;
    public LedgerService(JdbcTemplate db,CommunityApplicationService communities,cn.community.carbon.audit.AuditService audit) { this.audit=audit;
        this.db=db;
        this.communities=communities;
    }

    // Caller holds the resident_affiliation lock. This method joins its business transaction.
    @Transactional(propagation=Propagation.MANDATORY)
    public long post(long account,long membership,long community,String source,Long sourceId,String requestId,
                     long delta,BigDecimal carbon,long theoretical,String reason,long operator) {
        long before=db.queryForObject("SELECT balance FROM membership_ledger WHERE membership_id=? FOR UPDATE",Long.class,membership);
        long after;
        try { after=Math.addExact(before,delta); }
        catch(ArithmeticException e) { throw new ResponseStatusException(CONFLICT,"积分余额超出范围"); }
        if(after<0) throw new ResponseStatusException(CONFLICT,"积分余额不足");
        db.update("UPDATE membership_ledger SET balance=? WHERE membership_id=?",after,membership);
        db.update("""
            INSERT INTO points_ledger(account_id,membership_id,community_id,source_type,source_id,request_id,
              delta,balance_after,carbon_kg,theoretical_points,reason,operator_id) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
            """,account,membership,community,source,sourceId,requestId,delta,after,carbon,theoretical,reason,operator);
        long id=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class); audit.record(operator,community,"POINT_"+source,"POINTS_LEDGER",id,reason); return id;
    }

    @Transactional
    public Map<String,Object> adjust(long actor,long community,long membership,long delta,String reason,String request) {
        communities.requireAdmin(actor,community);
        if(delta==0 || reason==null || reason.isBlank() || reason.length()>500 || request==null || request.isBlank() || request.length()>80)
            throw new ResponseStatusException(BAD_REQUEST,"调分须填写非零整数、理由及请求编号");
        var members=db.queryForList("SELECT account_id FROM membership WHERE id=? AND community_id=?",Long.class,membership,community);
        if(members.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        long resident=members.getFirst();
        var current=db.queryForObject("SELECT membership_id FROM resident_affiliation WHERE account_id=? FOR UPDATE",Long.class,resident);
        cn.community.carbon.account.ActiveAccounts.require(db,resident);
        var previous=db.queryForList("SELECT id,membership_id,delta,reason FROM points_ledger WHERE community_id=? AND request_id=? FOR UPDATE",community,request);
        if(!previous.isEmpty()) {
            var entry=previous.getFirst();
            if(((Number)entry.get("membership_id")).longValue()!=membership || ((Number)entry.get("delta")).longValue()!=delta || !reason.strip().equals(entry.get("reason")))
                throw new ResponseStatusException(CONFLICT,"请求编号已用于其他调分");
            return entry(((Number)entry.get("id")).longValue());
        }
        if(current==null || current!=membership || db.queryForList("SELECT id FROM membership WHERE id=? AND ended_at IS NULL",membership).isEmpty())
            throw new ResponseStatusException(CONFLICT,"历史账本只读");
        long id=post(resident,membership,community,"MANUAL",null,request,delta,BigDecimal.ZERO,0,reason.strip(),actor);
        return entry(id);
    }

    private static final String ENTRIES="""
        SELECT l.id,l.membership_id AS membershipId,l.community_id AS communityId,l.account_id AS accountId,
          l.source_type AS sourceType,l.source_id AS sourceId,l.request_id AS requestId,l.delta,l.balance_after AS balanceAfter,
          l.carbon_kg AS carbonKg,l.theoretical_points AS theoreticalPoints,l.reason,l.operator_id AS operatorId,
          l.created_at AS createdAt,c.basis,c.quantity,c.unit,c.coefficient,c.points_per_kg AS pointsPerKg,
          c.rule_version_id AS ruleVersionId,c.behavior_date AS behaviorDate,c.category
        FROM points_ledger l LEFT JOIN carbon_claim c ON l.source_type='CLAIM' AND c.id=l.source_id
        """;
    // A duplicate may have waited behind another commit after creating its RR snapshot.
    // Return the current committed row, just like the idempotency lookup above.
    private Map<String,Object> entry(long id) { return db.queryForMap(ENTRIES+" WHERE l.id=? FOR UPDATE",id); }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> mine(long actor) {
        var accounts=db.queryForList("""
            SELECT m.id AS membershipId,m.community_id AS communityId,c.name AS communityName,l.balance,
              m.joined_at AS joinedAt,m.ended_at AS endedAt,(m.ended_at IS NULL) AS active
            FROM membership m JOIN membership_ledger l ON l.membership_id=m.id JOIN community c ON c.id=m.community_id
            WHERE m.account_id=? ORDER BY m.id DESC
            """,actor);
        var entries=db.queryForList(ENTRIES+" WHERE l.account_id=? ORDER BY l.id DESC",actor);
        BigDecimal carbon=db.queryForObject("SELECT COALESCE(SUM(carbon_kg),0) FROM points_ledger WHERE account_id=?",BigDecimal.class,actor);
        return Map.of("accounts",accounts,"entries",entries,"carbonKg",carbon);
    }
    public List<Map<String,Object>> accounts(long actor,long community) {
        communities.requireAdmin(actor,community);
        return db.queryForList("""
            SELECT m.id AS membershipId,m.account_id AS accountId,u.username,u.display_name AS displayName,l.balance,
              (m.ended_at IS NULL) AS active FROM membership m JOIN carbon_account u ON u.id=m.account_id
            JOIN membership_ledger l ON l.membership_id=m.id WHERE m.community_id=? ORDER BY m.id DESC
            """,community);
    }
    public List<Map<String,Object>> managedEntries(long actor,long community) {
        communities.requireAdmin(actor,community);
        return db.queryForList(ENTRIES+" WHERE l.community_id=? ORDER BY l.id DESC",community);
    }
}


