package cn.community.carbon.activity;

import cn.community.carbon.community.CommunityApplicationService;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class ActivityService {
    public static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    public record Rule(@NotBlank @Size(max=80) String category, @NotBlank @Size(max=24) String unit,
                       @NotNull @Positive @Digits(integer=4,fraction=6) BigDecimal coefficient,
                       @NotBlank @Size(max=1000) String basis,
                       @NotNull @Min(0) @Max(1000000000) Integer basePoints,
                       @NotNull @PositiveOrZero @Digits(integer=4,fraction=3) BigDecimal pointsPerKg,
                       @NotNull @Min(0) @Max(1000000000) Integer dailyLimit,
                       @NotNull @Min(0) @Max(1000000000) Integer monthlyLimit) {}
    public record Event(@NotBlank @Size(max=120) String title, @NotBlank @Size(max=2000) String description,
                        @NotNull LocalDateTime startsAt, @NotNull LocalDateTime endsAt, @NotNull LocalDateTime signupDeadline,
                        @NotBlank @Size(max=500) String proofRequirement, @Positive long ruleVersionId) {}
    public record Membership(long id,long community) {}
    public record EventState(String status,LocalDateTime start,LocalDateTime end,LocalDateTime deadline,long version) {}

    private final JdbcTemplate db;
    private final cn.community.carbon.audit.AuditService audit;
    private final CommunityApplicationService communities;
    public ActivityService(JdbcTemplate db,CommunityApplicationService communities,cn.community.carbon.audit.AuditService audit) { this.audit=audit;
        this.db=db;
        this.communities=communities;
    }
    private long lastId() { return db.queryForObject("SELECT LAST_INSERT_ID()",Long.class); }

    public List<Map<String,Object>> rules(long actor,long community) {
        communities.requireAdmin(actor,community);
        return db.queryForList("""
            SELECT r.id,r.version_no AS version,r.category,r.unit,r.coefficient,r.basis,r.base_points AS basePoints,
              r.points_per_kg AS pointsPerKg,r.daily_limit AS dailyLimit,r.monthly_limit AS monthlyLimit,
              NOT EXISTS(SELECT 1 FROM activity_rule_version n WHERE n.previous_id=r.id) AS `current`
            FROM activity_rule_version r WHERE r.community_id=? ORDER BY r.id DESC
            """,community);
    }
    @Transactional
    public long saveRule(long actor,long community,Long previous,Rule rule) {
        communities.requireAdmin(actor,community);
        int version=1;
        if(previous!=null) {
            var versions=db.queryForList("SELECT version_no FROM activity_rule_version WHERE id=? AND community_id=? FOR UPDATE",Integer.class,previous,community);
            if(versions.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
            version=versions.getFirst()+1;
        }
        db.update("""
            INSERT INTO activity_rule_version(community_id,previous_id,version_no,category,unit,coefficient,basis,base_points,points_per_kg,daily_limit,monthly_limit)
            VALUES(?,?,?,?,?,?,?,?,?,?,?)
            """,community,previous,version,rule.category().strip(),rule.unit().strip(),rule.coefficient(),rule.basis().strip(),
            rule.basePoints(),rule.pointsPerKg(),rule.dailyLimit(),rule.monthlyLimit());
        long created=lastId();audit.record(actor,community,"RULE_SAVE","RULE",created,"保存规则版本");return created;
    }
    @Transactional
    public long saveEvent(long actor,long community,Long id,Event event) {
        communities.requireAdmin(actor,community);
        if(!event.startsAt().isBefore(event.endsAt()) || event.signupDeadline().isAfter(event.endsAt()))
            throw new ResponseStatusException(BAD_REQUEST,"活动时间无效");
        if(db.queryForList("SELECT id FROM activity_rule_version WHERE id=? AND community_id=?",event.ruleVersionId(),community).isEmpty())
            throw new ResponseStatusException(NOT_FOUND);
        if(id==null) {
            db.update("""
                INSERT INTO activity(community_id,rule_version_id,title,description,starts_at,ends_at,signup_deadline,proof_requirement)
                VALUES(?,?,?,?,?,?,?,?)
                """,community,event.ruleVersionId(),event.title().strip(),event.description().strip(),event.startsAt(),
                event.endsAt(),event.signupDeadline(),event.proofRequirement().strip());
            long created=lastId();audit.record(actor,community,"ACTIVITY_CREATE","ACTIVITY",created,"发布活动");return created;
        }
        lockPublished(id,community);
        db.update("""
            UPDATE activity SET rule_version_id=?,title=?,description=?,starts_at=?,ends_at=?,signup_deadline=?,proof_requirement=? WHERE id=?
            """,event.ruleVersionId(),event.title().strip(),event.description().strip(),event.startsAt(),event.endsAt(),
            event.signupDeadline(),event.proofRequirement().strip(),id);
        audit.record(actor,community,"ACTIVITY_UPDATE","ACTIVITY",id,"修改活动");return id;
    }

    private static final String EVENT_COLUMNS="""
        SELECT a.id,a.community_id AS communityId,a.title,a.description,a.status,
          DATE_FORMAT(a.starts_at,'%Y-%m-%dT%H:%i:%s') AS startsAt,DATE_FORMAT(a.ends_at,'%Y-%m-%dT%H:%i:%s') AS endsAt,
          DATE_FORMAT(a.signup_deadline,'%Y-%m-%dT%H:%i:%s') AS signupDeadline,a.proof_requirement AS proofRequirement,
          r.id AS ruleVersionId,r.version_no AS version,r.category,r.unit,r.basis,r.coefficient,r.base_points AS basePoints,
          r.points_per_kg AS pointsPerKg,r.daily_limit AS dailyLimit,r.monthly_limit AS monthlyLimit
        """;
    private static final String EVENT_FROM=" FROM activity a JOIN activity_rule_version r ON r.id=a.rule_version_id ";
    public List<Map<String,Object>> managedEvents(long actor,long community) {
        communities.requireAdmin(actor,community);
        return db.queryForList(EVENT_COLUMNS+EVENT_FROM+" WHERE a.community_id=? ORDER BY a.id DESC",community);
    }
    public List<Map<String,Object>> residentEvents(long actor,Long id) {
        var sql=EVENT_COLUMNS+",e.id AS enrollmentId,e.status AS enrollmentStatus "+EVENT_FROM+"""
            JOIN membership m ON m.community_id=a.community_id AND m.active_account=?
            LEFT JOIN activity_enrollment e ON e.activity_id=a.id AND e.membership_id=m.id
            """;
        if(id==null) return db.queryForList(sql+" ORDER BY a.id DESC",actor);
        var row=db.queryForList(sql+" WHERE a.id=?",actor,id);
        if(row.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return row;
    }

    // All resident writes acquire this row before the activity or claim row.
    public Membership lockMembership(long actor) {
        var ids=db.queryForList("SELECT membership_id FROM resident_affiliation WHERE account_id=? FOR UPDATE",Long.class,actor);
        cn.community.carbon.account.ActiveAccounts.require(db,actor);
        if(ids.isEmpty() || ids.getFirst()==null) throw new ResponseStatusException(FORBIDDEN,"请先加入社区");
        long id=ids.getFirst();
        long community=db.queryForObject("SELECT community_id FROM membership WHERE id=?",Long.class,id);
        return new Membership(id,community);
    }
    public EventState lockEvent(long id,long community) {
        var rows=db.query("""
            SELECT status,starts_at,ends_at,signup_deadline,rule_version_id FROM activity WHERE id=? AND community_id=? FOR UPDATE
            """,(r,i)->new EventState(r.getString(1),r.getObject(2,LocalDateTime.class),r.getObject(3,LocalDateTime.class),
            r.getObject(4,LocalDateTime.class),r.getLong(5)),id,community);
        if(rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.getFirst();
    }
    public EventState lockPublished(long id,long community) {
        var event=lockEvent(id,community);
        if(!event.status().equals("PUBLISHED")) throw new ResponseStatusException(CONFLICT,"活动已取消");
        return event;
    }
    @Transactional
    public long enroll(long actor,long activity) {
        var membership=lockMembership(actor);
        var event=lockPublished(activity,membership.community());
        if(!LocalDateTime.now(BEIJING).isBefore(event.deadline())) throw new ResponseStatusException(CONFLICT,"报名已截止");
        db.update("INSERT INTO activity_enrollment(activity_id,community_id,membership_id,account_id) VALUES(?,?,?,?)",
            activity,membership.community(),membership.id(),actor);
        long created=lastId();audit.record(actor,membership.community(),"ENROLL","ENROLLMENT",created,"报名活动");return created;
    }

    @Transactional
    public void cancel(long actor,long community,long activity) {
        communities.requireAdmin(actor,community);
        lockPublished(activity,community);
        audit.record(actor,community,"ACTIVITY_CANCEL","ACTIVITY",activity,"取消活动");
        db.update("UPDATE activity SET status='CANCELLED' WHERE id=?",activity);
        db.update("""
            INSERT INTO resident_notice(account_id,community_id,activity_id,message)
            SELECT e.account_id,e.community_id,a.id,CONCAT('活动「',a.title,'」已取消。此前提交的申报可继续审核。')
            FROM activity_enrollment e JOIN activity a ON a.id=e.activity_id WHERE a.id=? AND e.status='ACTIVE'
            """,activity);
        db.update("""
            UPDATE activity_enrollment e SET status='CANCELLED' WHERE activity_id=? AND status='ACTIVE'
              AND NOT EXISTS(SELECT 1 FROM carbon_claim c WHERE c.active_enrollment=e.id)
            """,activity);
    }
    public List<Map<String,Object>> roster(long actor,long community,long activity) {
        communities.requireAdmin(actor,community);
        if(db.queryForList("SELECT id FROM activity WHERE id=? AND community_id=?",activity,community).isEmpty())
            throw new ResponseStatusException(NOT_FOUND);
        return db.queryForList("""
            SELECT e.id,u.username,u.display_name AS displayName,e.status,e.enrolled_at AS enrolledAt,
              (SELECT c.status FROM carbon_claim c WHERE c.enrollment_id=e.id ORDER BY c.id DESC LIMIT 1) AS claimStatus
            FROM activity_enrollment e JOIN carbon_account u ON u.id=e.account_id WHERE e.activity_id=? ORDER BY e.id
            """,activity);
    }
    public List<Map<String,Object>> notices(long actor) {
        return db.queryForList("""
            SELECT id,community_id AS communityId,activity_id AS activityId,message,created_at AS createdAt
            FROM resident_notice WHERE account_id=? ORDER BY id DESC
            """,actor);
    }
}




