package cn.community.carbon.points;

import cn.community.carbon.auth.AccountService;
import com.fasterxml.jackson.databind.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
class PointAwardIT {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired AccountService accounts;
    @Autowired javax.sql.DataSource dataSource;
    record User(long id,String token) {}
    record Fixture(User admin,User resident,long community,long membership,long rule) {}
    User user() throws Exception {
        String name="pt"+UUID.randomUUID(),password=UUID.randomUUID().toString();
        long id=accounts.register(name,password).id();
        var result=call(post("/api/sessions"),null,Map.of("username",name,"password",password),200);
        return new User(id,"Bearer "+result.get("token").asText());
    }
    JsonNode call(MockHttpServletRequestBuilder request,User actor,Object body,int status) throws Exception {
        if(actor!=null) request.header("Authorization",actor.token());
        if(body!=null) request.contentType("application/json").content(json.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
        return response.getContentAsByteArray().length==0?json.nullNode():json.readTree(response.getContentAsByteArray());
    }
    long last() { return db.queryForObject("SELECT LAST_INSERT_ID()",Long.class); }
    Fixture fixture(int day,int month) throws Exception {
        User admin=user(),resident=user();
        String name="积分社区"+UUID.randomUUID();
        db.update("INSERT INTO community_application(applicant_id,name,description,contact,status) VALUES(?,?,'测试','办公室','APPROVED')",admin.id(),name);
        db.update("INSERT INTO community(application_id,owner_id,name,description,contact) SELECT id,applicant_id,name,description,contact FROM community_application WHERE name=?",name);
        long community=db.queryForObject("SELECT id FROM community WHERE name=?",Long.class,name);
        db.update("INSERT INTO community_admin VALUES(?,?)",community,admin.id());
        db.update("INSERT INTO membership(account_id,community_id) VALUES(?,?)",resident.id(),community);
        long membership=db.queryForObject("SELECT id FROM membership WHERE active_account=?",Long.class,resident.id());
        db.update("UPDATE resident_affiliation SET membership_id=? WHERE account_id=?",membership,resident.id());
        db.update("INSERT INTO membership_ledger(membership_id) VALUES(?)",membership);
        db.update("INSERT INTO activity_rule_version(community_id,version_no,category,unit,coefficient,basis,base_points,points_per_kg,daily_limit,monthly_limit) VALUES(?,1,'骑行','公里',0.56,'提交时的公示依据',2,10,?,?)",community,day,month);
        long rule=db.queryForObject("SELECT MAX(id) FROM activity_rule_version WHERE community_id=?",Long.class,community);
        return new Fixture(admin,resident,community,membership,rule);
    }
    long claim(Fixture f,LocalDate date,String quantity) {
        db.update("INSERT INTO activity(community_id,rule_version_id,title,description,starts_at,ends_at,signup_deadline,proof_requirement) VALUES(?,?,'骑行','测试',?,?,?,'截图')",f.community(),f.rule(),date.minusDays(1).atStartOfDay(),LocalDate.now().plusDays(2).atStartOfDay(),LocalDate.now().plusDays(1).atStartOfDay());
        long activity=db.queryForObject("SELECT MAX(id) FROM activity WHERE community_id=?",Long.class,f.community());
        db.update("INSERT INTO activity_enrollment(activity_id,community_id,membership_id,account_id) VALUES(?,?,?,?)",activity,f.community(),f.membership(),f.resident().id());
        long enrollment=db.queryForObject("SELECT id FROM activity_enrollment WHERE activity_id=?",Long.class,activity);
        db.update("""
            INSERT INTO carbon_claim(enrollment_id,account_id,community_id,membership_id,quantity,behavior_date,rule_version_id,
              category,unit,coefficient,basis,base_points,points_per_kg,daily_limit,monthly_limit)
            SELECT ?,?,?,?,?,?,id,category,unit,coefficient,basis,base_points,points_per_kg,daily_limit,monthly_limit FROM activity_rule_version WHERE id=?
            """,enrollment,f.resident().id(),f.community(),f.membership(),new BigDecimal(quantity),date,f.rule());
        return db.queryForObject("SELECT id FROM carbon_claim WHERE enrollment_id=?",Long.class,enrollment);
    }
    JsonNode approve(Fixture f,long claim) throws Exception {
        return call(post("/api/admin/claims/"+claim+"/decision"),f.admin(),Map.of("approved",true),200);
    }
    long balance(Fixture f) { return db.queryForObject("SELECT balance FROM membership_ledger WHERE membership_id=?",Long.class,f.membership()); }
    LocalDate today() { return LocalDate.now(ZoneId.of("Asia/Shanghai")); }

    @Test void awardsSnapshotSixteenAndRepeatedApprovalWritesOneLedgerEntry() throws Exception {
        var f=fixture(50,200); long id=claim(f,today(),"2.5");
        var preview=call(get("/api/admin/communities/"+f.community()+"/claims"),f.admin(),null,200).get(0);
        assertThat(preview.path("estimatedCarbonKg").decimalValue()).isEqualByComparingTo("1.4");
        assertThat(preview.path("estimatedPoints").asLong()).isEqualTo(16);
        db.update("INSERT INTO activity_rule_version(community_id,previous_id,version_no,category,unit,coefficient,basis,base_points,points_per_kg,daily_limit,monthly_limit) VALUES(?,?,2,'骑行','公里',9,'新依据',99,99,999,999)",f.community(),f.rule());
        var award=approve(f,id);
        assertThat(award.get("carbonKg").decimalValue()).isEqualByComparingTo("1.4");
        assertThat(award.get("theoreticalPoints").asLong()).isEqualTo(16);
        assertThat(award.get("awardedPoints").asLong()).isEqualTo(16);
        approve(f,id);
        var ledger=call(get("/api/me/ledger"),f.resident(),null,200);
        assertThat(balance(f)).isEqualTo(16);
        assertThat(ledger.get("entries")).hasSize(1);
        assertThat(ledger.get("entries").get(0).get("delta").asLong()).isEqualTo(16);
        assertThat(ledger.get("entries").get(0).get("sourceId").asLong()).isEqualTo(id);
        assertThat(ledger.get("entries").get(0).get("basis").asText()).isEqualTo("提交时的公示依据");
        assertThat(ledger.get("accounts").get(0).get("balance").asLong()).isEqualTo(16);
    }
    @Test void floorsDecimalPointsBeforeClippingAndPreservesZeroAwardCarbon() throws Exception {
        var f=fixture(21,21);
        assertThat(approve(f,claim(f,today(),"2.5")).get("awardedPoints").asLong()).isEqualTo(16);
        var clipped=approve(f,claim(f,today(),"2.5"));
        assertThat(clipped.get("awardedPoints").asLong()).isEqualTo(5);
        assertThat(clipped.get("reason").asText()).contains("日额度");
        var capped=approve(f,claim(f,today().withDayOfMonth(Math.max(1,today().getDayOfMonth()-1)),"2.5"));
        assertThat(capped.get("awardedPoints").asLong()).isZero();
        assertThat(capped.get("carbonKg").decimalValue()).isEqualByComparingTo("1.4");
        assertThat(capped.get("reason").asText()).contains("月额度");
        var ledger=call(get("/api/me/ledger"),f.resident(),null,200);
        assertThat(ledger.get("entries")).hasSize(3);
        assertThat(ledger.get("carbonKg").decimalValue()).isEqualByComparingTo("4.2");
        assertThat(balance(f)).isEqualTo(21);
        var fractional=fixture(100,100);
        var floor=approve(fractional,claim(fractional,today(),"0.123"));
        assertThat(floor.get("theoreticalPoints").asLong()).isEqualTo(2);
        assertThat(floor.get("carbonKg").decimalValue()).isEqualByComparingTo("0.06888");
    }
    @Test void usesBehaviorMonthRatherThanReviewDateAcrossRealMonthEnd() throws Exception {
        var f=fixture(100,16); LocalDate end=today().withDayOfMonth(1).minusDays(1);
        approve(f,claim(f,end,"2.5"));
        assertThat(approve(f,claim(f,end.minusDays(1),"2.5")).get("awardedPoints").asLong()).isZero();
        assertThat(approve(f,claim(f,end.plusDays(1),"2.5")).get("awardedPoints").asLong()).isEqualTo(16);
        assertThat(balance(f)).isEqualTo(32);
    }
    @Test void concurrentApprovalsCompeteForOneRemainingQuota() throws Exception {
        var f=fixture(21,200); approve(f,claim(f,today(),"2.5"));
        long a=claim(f,today(),"2.5"),b=claim(f,today(),"2.5");
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var first=pool.submit(()->{start.await();return approve(f,a).get("awardedPoints").asLong();});
            var second=pool.submit(()->{start.await();return approve(f,b).get("awardedPoints").asLong();});
            start.countDown();
            assertThat(List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(5L,0L);
        }
        assertThat(balance(f)).isEqualTo(21);
    }
    @Test void concurrentDoubleReviewCreditsOnlyOnce() throws Exception {
        var f=fixture(100,200); long id=claim(f,today(),"2.5");
        var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(()->{start.await();return approve(f,id);});
            var b=pool.submit(()->{start.await();return approve(f,id);});
            start.countDown(); a.get(15,TimeUnit.SECONDS);b.get(15,TimeUnit.SECONDS);
        }
        assertThat(balance(f)).isEqualTo(16);
        assertThat(call(get("/api/me/ledger"),f.resident(),null,200).get("entries")).hasSize(1);
    }

    // Both HTTP transactions establish their snapshots before queueing for the same lock.
    // Watching MySQL's own process list makes this ordering explicit rather than timing a sleep.
    List<JsonNode> concurrentBehindAffiliationLock(Fixture f,Callable<JsonNode> request) throws Exception {
        try(var lock=dataSource.getConnection();var pool=Executors.newFixedThreadPool(2)) {
            lock.setAutoCommit(false);
            try(var statement=lock.prepareStatement("SELECT membership_id FROM resident_affiliation WHERE account_id=? FOR UPDATE")) {
                statement.setLong(1,f.resident().id());
                try(var result=statement.executeQuery()) { assertThat(result.next()).isTrue(); }
            }
            var first=pool.submit(request);var second=pool.submit(request);
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                long waiting=0;
                while(System.nanoTime()<deadline) {
                    waiting=db.queryForList("SHOW FULL PROCESSLIST").stream()
                        .map(row->Objects.toString(row.get("Info"),""))
                        .filter(sql->sql.contains("resident_affiliation") && sql.contains("FOR UPDATE")).count();
                    if(waiting>=2) break;
                    Thread.sleep(20);
                }
                assertThat(waiting).as("two HTTP requests reached the held affiliation lock").isGreaterThanOrEqualTo(2);
            } finally { lock.rollback(); }
            return List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));
        }
    }

    @Test void waitingDuplicateApprovalReturnsCommittedFinalResultToBothCallers() throws Exception {
        var f=fixture(100,200);long id=claim(f,today(),"2.5");
        for(var response:concurrentBehindAffiliationLock(f,()->approve(f,id))) {
            assertThat(response.path("status").asText()).isEqualTo("APPROVED");
            assertThat(response.path("carbonKg").decimalValue()).isEqualByComparingTo("1.4");
            assertThat(response.path("theoreticalPoints").asLong()).isEqualTo(16);
            assertThat(response.path("awardedPoints").asLong()).isEqualTo(16);
        }
        assertThat(balance(f)).isEqualTo(16);
        assertThat(call(get("/api/me/ledger"),f.resident(),null,200).get("entries")).hasSize(1);
    }

    @Test void waitingDuplicateAdjustmentReturnsSameCommittedEntryToBothCallers() throws Exception {
        var f=fixture(100,200);String request=UUID.randomUUID().toString();
        var responses=concurrentBehindAffiliationLock(f,()->adjustment(f,10,"补录",request,200));
        assertThat(responses.get(0).path("id").asLong()).isPositive().isEqualTo(responses.get(1).path("id").asLong());
        for(var response:responses) {
            assertThat(response.path("delta").asLong()).isEqualTo(10);
            assertThat(response.path("balanceAfter").asLong()).isEqualTo(10);
            assertThat(response.path("requestId").asText()).isEqualTo(request);
        }
        assertThat(balance(f)).isEqualTo(10);
        assertThat(call(get("/api/me/ledger"),f.resident(),null,200).get("entries")).hasSize(1);
    }
    @Test void quotaSurvivesMembershipPeriodAndOldLedgerCannotBeAdjusted() throws Exception {
        var f=fixture(21,200); approve(f,claim(f,today(),"2.5"));
        db.update("UPDATE membership SET ended_at=CURRENT_TIMESTAMP WHERE id=?",f.membership());
        db.update("INSERT INTO membership(account_id,community_id) VALUES(?,?)",f.resident().id(),f.community());
        long fresh=db.queryForObject("SELECT id FROM membership WHERE active_account=?",Long.class,f.resident().id());
        db.update("INSERT INTO membership_ledger(membership_id) VALUES(?)",fresh);
        db.update("UPDATE resident_affiliation SET membership_id=? WHERE account_id=?",fresh,f.resident().id());
        var next=new Fixture(f.admin(),f.resident(),f.community(),fresh,f.rule());
        assertThat(approve(next,claim(next,today(),"2.5")).get("awardedPoints").asLong()).isEqualTo(5);
        adjustment(f,1,"旧账不可改",UUID.randomUUID().toString(),409);
        var ledger=call(get("/api/me/ledger"),f.resident(),null,200);
        assertThat(ledger.get("accounts")).hasSize(2);
        assertThat(balance(f)).isEqualTo(16);assertThat(balance(next)).isEqualTo(5);
    }
    JsonNode adjustment(Fixture f,long delta,String reason,String request,int status) throws Exception {
        return call(post("/api/admin/point-adjustments"),f.admin(),Map.of("communityId",f.community(),"membershipId",f.membership(),"delta",delta,"reason",reason,"requestId",request),status);
    }
    @Test void manualAdjustmentRequiresReasonTenantScopeIdempotencyAndNonnegativeBalance() throws Exception {
        var f=fixture(50,200);String request=UUID.randomUUID().toString();
        adjustment(f,10," ",request,400);
        adjustment(f,10,"补录",request,200);adjustment(f,10,"补录",request,200);
        adjustment(f,11,"补录",request,409);
        adjustment(f,-11,"扣减",UUID.randomUUID().toString(),409);
        adjustment(f,-10,"纠正补录",UUID.randomUUID().toString(),200);
        var other=fixture(50,200);
        call(post("/api/admin/point-adjustments"),other.admin(),Map.of("communityId",f.community(),"membershipId",f.membership(),"delta",1,"reason","越权","requestId",UUID.randomUUID().toString()),403);
        assertThat(balance(f)).isZero();
        assertThat(call(get("/api/me/ledger"),f.resident(),null,200).get("entries")).hasSize(2);
        assertThat(call(get("/api/me/ledger"),other.resident(),null,200).get("entries")).hasSize(0);
    }
    @Test void rejectsThenResubmitsAndApprovesClaimSubmittedBeforeCancellation() throws Exception {
        var f=fixture(50,200);long id=claim(f,today(),"2.5");
        call(post("/api/admin/claims/"+id+"/decision"),f.admin(),Map.of("approved",false,"reason"," "),400);
        call(post("/api/admin/claims/"+id+"/decision"),f.admin(),Map.of("approved",false,"reason","截图模糊"),200);
        call(post("/api/admin/claims/"+id+"/decision"),f.admin(),Map.of("approved",true),409);
        long activity=db.queryForObject("SELECT activity_id FROM activity_enrollment WHERE id=(SELECT enrollment_id FROM carbon_claim WHERE id=?)",Long.class,id);
        var bytes=new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,2,1),"png",bytes);
        long retry=call(multipart("/api/me/activities/"+activity+"/claims").file(new org.springframework.mock.web.MockMultipartFile("file","proof.png","image/png",bytes.toByteArray())).param("quantity","2.5").param("behaviorDate",today().toString()),f.resident(),null,201).get("id").asLong();
        call(post("/api/admin/communities/"+f.community()+"/activities/"+activity+"/cancel"),f.admin(),null,204);
        assertThat(approve(f,retry).get("awardedPoints").asLong()).isEqualTo(16);
        assertThat(balance(f)).isEqualTo(16);
        var outsider=user();
        call(post("/api/admin/claims/"+retry+"/decision"),outsider,Map.of("approved",true),403);
    }
}
