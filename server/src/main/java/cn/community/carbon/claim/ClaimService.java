package cn.community.carbon.claim;

import cn.community.carbon.activity.ActivityService;
import cn.community.carbon.community.CommunityApplicationService;
import cn.community.carbon.proof.ClaimImage;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class ClaimService {
    private final JdbcTemplate db;
    private final cn.community.carbon.audit.AuditService audit;
    private final ActivityService activities;
    private final CommunityApplicationService communities;

    public ClaimService(JdbcTemplate db,ActivityService activities,CommunityApplicationService communities,cn.community.carbon.audit.AuditService audit) { this.audit=audit;
        this.db=db;
        this.activities=activities;
        this.communities=communities;
    }

    @Transactional
    public long submit(long actor,long activity,BigDecimal quantity,LocalDate date,ClaimImage proof) {
        var member=activities.lockMembership(actor);
        var event=activities.lockPublished(activity,member.community());
        var enrollments=db.queryForList("""
            SELECT id FROM activity_enrollment WHERE activity_id=? AND membership_id=? AND status='ACTIVE' FOR UPDATE
            """,Long.class,activity,member.id());
        if(enrollments.isEmpty()) throw new ResponseStatusException(CONFLICT,"请先报名");
        var now=LocalDateTime.now(ActivityService.BEIJING);
        if(!now.isBefore(event.end())) throw new ResponseStatusException(CONFLICT,"活动已结束");
        if(quantity.signum()<=0 || quantity.scale()>3 || quantity.compareTo(new BigDecimal("999999999.999"))>0)
            throw new ResponseStatusException(BAD_REQUEST,"行为数量无效");
        if(now.isBefore(event.start()) || date.isBefore(event.start().toLocalDate()) || date.isAfter(event.end().toLocalDate()) || date.isAfter(now.toLocalDate()))
            throw new ResponseStatusException(BAD_REQUEST,"行为日期须在活动期间且不可晚于今天");
        db.update("""
            INSERT INTO carbon_claim(enrollment_id,account_id,community_id,membership_id,quantity,behavior_date,rule_version_id,
              category,unit,coefficient,basis,base_points,points_per_kg,daily_limit,monthly_limit)
            SELECT ?,?,?,?,?,?,id,category,unit,coefficient,basis,base_points,points_per_kg,daily_limit,monthly_limit
            FROM activity_rule_version WHERE id=?
            """,enrollments.getFirst(),actor,member.community(),member.id(),quantity,date,event.version());
        long id=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        db.update("INSERT INTO claim_proof(claim_id,community_id,media_type,content) VALUES(?,?,?,?)",id,member.community(),proof.mediaType(),proof.content());
        audit.record(actor,member.community(),"CLAIM_SUBMIT","CLAIM",id,"提交申报");return id;
    }

    @Transactional
    public void withdraw(long actor,long claim) {
        var member=activities.lockMembership(actor);
        var rows=db.queryForList("""
            SELECT e.activity_id FROM carbon_claim c JOIN activity_enrollment e ON e.id=c.enrollment_id
            WHERE c.id=? AND c.account_id=? AND c.membership_id=?
            """,Long.class,claim,actor,member.id());
        if(rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var event=activities.lockEvent(rows.getFirst(),member.community());
        if(db.update("UPDATE carbon_claim SET status='WITHDRAWN' WHERE id=? AND status='PENDING'",claim)!=1)
            throw new ResponseStatusException(CONFLICT);
        audit.record(actor,member.community(),"CLAIM_WITHDRAW","CLAIM",claim,"撤回申报");if("CANCELLED".equals(event.status())) db.update("""
            UPDATE activity_enrollment e JOIN carbon_claim c ON c.enrollment_id=e.id SET e.status='CANCELLED' WHERE c.id=?
            """,claim);
    }

    private static final String CLAIMS="""
        SELECT c.id,c.community_id AS communityId,c.enrollment_id AS enrollmentId,c.membership_id AS membershipId,
          c.account_id AS accountId,u.display_name AS displayName,c.status,c.reason,c.quantity,c.behavior_date AS behaviorDate,
          c.rule_version_id AS ruleVersionId,c.category,c.unit,c.coefficient,c.basis,c.base_points AS basePoints,
          c.points_per_kg AS pointsPerKg,c.daily_limit AS dailyLimit,c.monthly_limit AS monthlyLimit,
          (c.quantity*c.coefficient) AS estimatedCarbonKg,
          FLOOR(c.base_points+c.quantity*c.coefficient*c.points_per_kg) AS estimatedPoints,
          c.carbon_kg AS carbonKg,c.theoretical_points AS theoreticalPoints,c.awarded_points AS awardedPoints,
          c.reviewer_id AS reviewerId,c.decided_at AS decidedAt,
          c.submitted_at AS submittedAt,a.id AS activityId,a.title AS activityTitle,p.id AS proofId
        FROM carbon_claim c JOIN activity_enrollment e ON e.id=c.enrollment_id JOIN activity a ON a.id=e.activity_id
        JOIN carbon_account u ON u.id=c.account_id LEFT JOIN claim_proof p ON p.claim_id=c.id
        """;

    public List<Map<String,Object>> mine(long actor) {
        return db.queryForList(CLAIMS+" WHERE c.account_id=? ORDER BY c.id DESC",actor);
    }
    public List<Map<String,Object>> review(long actor,long community) {
        communities.requireAdmin(actor,community);
        return db.queryForList(CLAIMS+" WHERE c.community_id=? ORDER BY c.id DESC",community);
    }
    public ClaimImage proof(long actor,long id) {
        var rows=db.query("""
            SELECT p.media_type,p.content FROM claim_proof p JOIN carbon_claim c ON c.id=p.claim_id
            WHERE p.id=? AND (c.account_id=? OR EXISTS(SELECT 1 FROM community_admin a
              WHERE a.community_id=c.community_id AND a.account_id=?))
            """,(rs,i)->new ClaimImage(rs.getString(1),rs.getBytes(2)),id,actor,actor);
        if(rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.getFirst();
    }
}



