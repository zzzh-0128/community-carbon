package cn.community.carbon.points;

import cn.community.carbon.community.CommunityApplicationService;
import java.math.*;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class PointAwardService {
    private final JdbcTemplate db;
    private final cn.community.carbon.audit.AuditService audit;
    private final CommunityApplicationService communities;
    private final LedgerService ledger;
    public PointAwardService(JdbcTemplate db,CommunityApplicationService communities,LedgerService ledger,cn.community.carbon.audit.AuditService audit) { this.audit=audit;
        this.db=db;this.communities=communities;this.ledger=ledger;
    }
    private record Claim(long account,long community,long membership,String status,String category,LocalDate date,
                         BigDecimal quantity,BigDecimal coefficient,int base,BigDecimal perKg,long day,long month) {}

    @Transactional
    public Map<String,Object> decide(long actor,long id,boolean approved,String reason) {
        if(reason!=null && reason.length()>500 || !approved && (reason==null || reason.isBlank()))
            throw new ResponseStatusException(BAD_REQUEST,"驳回须填写理由");
        var owners=db.queryForList("SELECT account_id,community_id FROM carbon_claim WHERE id=?",id);
        if(owners.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        long account=((Number)owners.getFirst().get("account_id")).longValue();
        long community=((Number)owners.getFirst().get("community_id")).longValue();
        communities.requireAdmin(actor,community);
        // Same first lock as claim submission, withdrawal, transfers and future redemption.
        Long current=db.queryForObject("SELECT membership_id FROM resident_affiliation WHERE account_id=? FOR UPDATE",Long.class,account);
        cn.community.carbon.account.ActiveAccounts.require(db,account);
        Claim c=db.queryForObject("""
            SELECT account_id,community_id,membership_id,status,category,behavior_date,quantity,coefficient,
              base_points,points_per_kg,daily_limit,monthly_limit FROM carbon_claim WHERE id=? FOR UPDATE
            """,(r,i)->new Claim(r.getLong(1),r.getLong(2),r.getLong(3),r.getString(4),r.getString(5),
                r.getObject(6,LocalDate.class),r.getBigDecimal(7),r.getBigDecimal(8),r.getInt(9),r.getBigDecimal(10),r.getLong(11),r.getLong(12)),id);
        String desired=approved?"APPROVED":"REJECTED";
        if(c.status().equals(desired)) return result(id);
        if(!c.status().equals("PENDING")) throw new ResponseStatusException(CONFLICT,"申报已处理");
        if(current==null || current!=c.membership() || db.queryForList("SELECT id FROM membership WHERE id=? AND ended_at IS NULL",c.membership()).isEmpty())
            throw new ResponseStatusException(CONFLICT,"申报所属成员关系已结束");
        if(!approved) {
            db.update("UPDATE carbon_claim SET status='REJECTED',reason=?,reviewer_id=?,decided_at=CURRENT_TIMESTAMP WHERE id=?",reason.strip(),actor,id);
            audit.record(actor,community,"CLAIM_REJECT","CLAIM",id,reason);return result(id);
        }
        BigDecimal carbon=c.quantity().multiply(c.coefficient());
        long theoretical=carbon.multiply(c.perKg()).add(BigDecimal.valueOf(c.base())).setScale(0,RoundingMode.FLOOR).longValueExact();
        long dailyUsed=lockQuota(c,"DAY",c.date());
        long monthlyUsed=lockQuota(c,"MONTH",c.date().withDayOfMonth(1));
        long dailyRemaining=Math.max(0,c.day()-dailyUsed),monthlyRemaining=Math.max(0,c.month()-monthlyUsed);
        long awarded=Math.min(theoretical,Math.min(dailyRemaining,monthlyRemaining));
        List<String> reasons=new ArrayList<>();
        if(awarded<theoretical && dailyRemaining<=awarded) reasons.add("日额度封顶");
        if(awarded<theoretical && monthlyRemaining<=awarded) reasons.add("月额度封顶");
        String explanation=reasons.isEmpty()?"按提交时规则发放":String.join("；",reasons);
        if(reason!=null && !reason.isBlank()) explanation=explanation+"；"+reason.strip();
        if(explanation.length()>500) throw new ResponseStatusException(BAD_REQUEST,"审核理由过长");
        consume(c,"DAY",c.date(),awarded);
        consume(c,"MONTH",c.date().withDayOfMonth(1),awarded);
        ledger.post(c.account(),c.membership(),c.community(),"CLAIM",id,null,awarded,carbon,theoretical,explanation,actor);
        db.update("""
            UPDATE carbon_claim SET status='APPROVED',carbon_kg=?,theoretical_points=?,awarded_points=?,reason=?,
              reviewer_id=?,decided_at=CURRENT_TIMESTAMP WHERE id=?
            """,carbon,theoretical,awarded,explanation,actor,id);
        audit.record(actor,community,"CLAIM_APPROVE","CLAIM",id,explanation);return result(id);
    }
    private long lockQuota(Claim c,String kind,LocalDate start) {
        db.update("""
            INSERT INTO point_quota(account_id,community_id,category,period_kind,period_start) VALUES(?,?,?,?,?)
            ON DUPLICATE KEY UPDATE allocated=allocated
            """,c.account(),c.community(),c.category(),kind,start);
        return db.queryForObject("""
            SELECT allocated FROM point_quota WHERE account_id=? AND community_id=? AND category=? AND period_kind=? AND period_start=? FOR UPDATE
            """,Long.class,c.account(),c.community(),c.category(),kind,start);
    }
    private void consume(Claim c,String kind,LocalDate start,long points) {
        db.update("UPDATE point_quota SET allocated=allocated+? WHERE account_id=? AND community_id=? AND category=? AND period_kind=? AND period_start=?",
            points,c.account(),c.community(),c.category(),kind,start);
    }
    private Map<String,Object> result(long id) {
        return db.queryForMap("""
            SELECT id,status,carbon_kg AS carbonKg,theoretical_points AS theoreticalPoints,awarded_points AS awardedPoints,
              reason,reviewer_id AS reviewerId,decided_at AS decidedAt FROM carbon_claim WHERE id=? FOR UPDATE
            """,id);
    }
}



