package cn.community.carbon.membership;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class TransferService {
    private final JdbcTemplate db;
    private final cn.community.carbon.audit.AuditService audit;
    public TransferService(JdbcTemplate db,cn.community.carbon.audit.AuditService audit) { this.audit=audit; this.db=db; }
    private long number(Map<String,Object> row,String key) { return ((Number)row.get(key)).longValue(); }
    private Map<String,Object> source(long actor,boolean locking) {
        var rows=db.queryForList("""
            SELECT m.id AS membershipId,m.community_id AS communityId,l.balance
            FROM resident_affiliation r JOIN membership m ON m.id=r.membership_id
            JOIN membership_ledger l ON l.membership_id=m.id
            WHERE r.account_id=? AND m.ended_at IS NULL
            """+(locking?" FOR UPDATE":""),actor);
        if(rows.isEmpty()) throw new ResponseStatusException(CONFLICT,"请先加入社区");
        var row=new LinkedHashMap<>(rows.getFirst());
        row.put("communityName",db.queryForObject("SELECT name FROM community WHERE id=?",String.class,number(row,"communityId")));
        return row;
    }
    private Map<String,Object> target(long community) {
        var rows=db.queryForList("SELECT id,name FROM community WHERE id=?",community);
        if(rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.getFirst();
    }
    // Current reads are essential: MembershipService may have established an RR
    // snapshot before waiting on affiliation. Writers share the affiliation lock.
    private Map<String,Integer> blockers(long membership,boolean locking) {
        String suffix=locking?" FOR UPDATE":"";
        int claims=db.queryForList("SELECT id FROM carbon_claim WHERE membership_id=? AND status='PENDING'"+suffix,membership).size();
        int orders=db.queryForList("SELECT id FROM reward_order WHERE membership_id=? AND status IN ('PENDING','READY')"+suffix,membership).size();
        return Map.of("pendingClaims",claims,"openOrders",orders);
    }
    private void clear(long membership) {
        var items=blockers(membership,true);
        if(items.get("pendingClaims")>0 || items.get("openOrders")>0)
            throw new ResponseStatusException(CONFLICT,"请先结清待审申报和待审核、待领取订单，再办理转社区");
    }
    private void lockResident(long actor) {
        db.queryForObject("SELECT account_id FROM resident_affiliation WHERE account_id=? FOR UPDATE",Long.class,actor);
        cn.community.carbon.account.ActiveAccounts.require(db,actor);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> preview(long actor,long community) {
        var destination=target(community);
        var row=new LinkedHashMap<>(source(actor,false));
        var items=blockers(number(row,"membershipId"),false);row.putAll(items);
        row.put("targetCommunityId",community);row.put("targetCommunityName",destination.get("name"));
        boolean pending=!db.queryForList("SELECT id FROM member_application WHERE pending_account=?",actor).isEmpty();
        row.put("hasPendingApplication",pending);
        row.put("canApply",number(row,"communityId")!=community && !pending && items.get("pendingClaims")==0 && items.get("openOrders")==0);
        return row;
    }
    @Transactional
    public long apply(long actor,long community) {
        lockResident(actor);target(community);
        var original=source(actor,true);
        if(number(original,"communityId")==community) throw new ResponseStatusException(CONFLICT,"已在该社区");
        if(!db.queryForList("SELECT id FROM member_application WHERE pending_account=? FOR UPDATE",actor).isEmpty())
            throw new ResponseStatusException(CONFLICT,"已有待审加入或转入申请");
        long membership=number(original,"membershipId");clear(membership);
        db.update("INSERT INTO member_application(account_id,community_id,application_type,source_membership_id) VALUES(?,?,'TRANSFER',?)",actor,community,membership);
        long id=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);audit.record(actor,community,"TRANSFER_APPLY","MEMBER_APPLICATION",id,"申请转入");return id;
    }
    // Called by MembershipService inside its decision transaction after locking
    // affiliation and the pending application. Any failure rolls back the decision.
    @Transactional(propagation=Propagation.MANDATORY)
    public void approve(long resident,long sourceMembership,long targetCommunity) {
        var original=source(resident,true);
        if(number(original,"membershipId")!=sourceMembership || number(original,"communityId")==targetCommunity)
            throw new ResponseStatusException(CONFLICT,"原社区归属已变化");
        clear(sourceMembership);
        db.update("UPDATE membership SET ended_at=CURRENT_TIMESTAMP WHERE id=?",sourceMembership);
        db.update("""
            UPDATE activity_enrollment e JOIN activity a ON a.id=e.activity_id SET e.status='CANCELLED'
            WHERE e.membership_id=? AND e.status='ACTIVE' AND a.ends_at>CONVERT_TZ(UTC_TIMESTAMP(),'+00:00','+08:00')
            """,sourceMembership);
        // Founders have a staff identity independent of resident affiliation.
        long sourceCommunity=number(original,"communityId");
        long owner=db.queryForObject("SELECT owner_id FROM community WHERE id=?",Long.class,sourceCommunity);
        if(owner!=resident) db.update("DELETE FROM community_admin WHERE community_id=? AND account_id=?",sourceCommunity,resident);
    }
}



