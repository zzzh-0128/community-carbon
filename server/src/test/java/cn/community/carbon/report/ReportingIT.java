package cn.community.carbon.report;
import cn.community.carbon.membership.MembershipService;

import cn.community.carbon.auth.AccountService;
import cn.community.carbon.community.CommunityApplicationService;
import cn.community.carbon.activity.ActivityService;
import cn.community.carbon.claim.ClaimService;
import cn.community.carbon.points.LedgerService;
import cn.community.carbon.proof.ClaimImage;
import cn.community.carbon.reward.RedemptionService;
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
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
class ReportingIT {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired AccountService accounts;
    @Autowired CommunityApplicationService communities;
    @Autowired MembershipService members;
    @Autowired ActivityService activities;
    @Autowired ClaimService claims;
    @Autowired LedgerService ledger;
    @Autowired cn.community.carbon.points.PointAwardService awards;
    @Autowired RedemptionService rewards;
    @Autowired javax.sql.DataSource dataSource;
    record User(long id,String token) {}
    record Fixture(User owner,User targetOwner,User resident,long source,long target,long membership) {}
    User user(boolean platform) throws Exception {
        String name="tr"+UUID.randomUUID(),password=UUID.randomUUID().toString();
        if(platform) accounts.bootstrapAdmin(name,password); else accounts.register(name,password);
        long id=accounts.authenticate(name,password);
        return new User(id,"Bearer "+call(post("/api/sessions"),null,Map.of("username",name,"password",password),200).path("token").asText());
    }
    JsonNode call(MockHttpServletRequestBuilder request,User actor,Object body,int expected) throws Exception {
        if(actor!=null) request.header("Authorization",actor.token());
        if(body!=null) request.contentType("application/json").content(json.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        return response.getContentAsByteArray().length==0?json.nullNode():json.readTree(response.getContentAsByteArray());
    }
    long community(User owner,User platform) {
        long application=communities.apply(owner.id(),"迁移"+UUID.randomUUID(),"低碳街区","办公室");
        return communities.decide(platform.id(),application,true,null).get("communityId");
    }
    Fixture fixture(boolean ownerResident) throws Exception {
        var platform=user(true);var owner=user(false);var targetOwner=user(false);var resident=ownerResident?owner:user(false);
        long source=community(owner,platform),target=community(targetOwner,platform);
        long join=members.apply(resident.id(),source);members.decide(owner.id(),source,join,true,null);
        long membership=((Number)members.current(resident.id()).get("membershipId")).longValue();
        ledger.adjust(owner.id(),source,membership,100,"验收初始余额",UUID.randomUUID().toString());
        return new Fixture(owner,targetOwner,resident,source,target,membership);
    }

    @Test void awardBehaviorDatesCompletedOrdersAndCsvReconcile() throws Exception {
        var f=fixture(false);var other=fixture(false);
        LocalDate date=LocalDate.now(ActivityService.BEIJING).minusDays(2);
        var now=LocalDateTime.now(ActivityService.BEIJING);
        long rule=activities.saveRule(f.owner().id(),f.source(),null,new ActivityService.Rule("步行","公里",new BigDecimal("1.4"),"测试",2,BigDecimal.TEN,5,100));
        long event=activities.saveEvent(f.owner().id(),f.source(),null,new ActivityService.Event("步行","测试",now.minusDays(4),now.plusDays(1),now.plusHours(1),"照片",rule));
        activities.enroll(f.resident().id(),event);
        long claim=claims.submit(f.resident().id(),event,BigDecimal.ONE,date,new ClaimImage("image/png",new byte[]{1}));
        awards.decide(f.owner().id(),claim,true,null);
        long reward=rewards.saveReward(f.owner().id(),f.source(),null,new RedemptionService.Reward("=危险,\"杯\"\n中文","测试",10,3,true,"领取",null)).get("id");
        long completed=((Number)rewards.redeem(f.resident().id(),reward,"one").get("id")).longValue();
        rewards.transition(f.owner().id(),f.source(),completed,"READY",null);
        rewards.transition(f.owner().id(),f.source(),completed,"COMPLETED",null);
        long cancelled=((Number)rewards.redeem(f.resident().id(),reward,"two").get("id")).longValue();
        rewards.transition(f.owner().id(),f.source(),cancelled,"CANCELLED","取消");
        String range="?from="+date+"&to="+date.plusDays(2),base="/api/admin/communities/"+f.source();
        var r=call(get(base+"/reports"+range),f.owner(),null,200);
        assertThat(r.path("awardedPoints").asLong()).isEqualTo(5);
        assertThat(r.path("carbonKg").decimalValue()).isEqualByComparingTo("1.4");
        assertThat(r.path("completedOrders").asLong()).isEqualTo(1);
        assertThat(r.path("cancelledOrders").asLong()).isEqualTo(1);
        assertThat(r.path("trend").get(0).path("awardedPoints").asLong()).isEqualTo(5);
        assertThat(r.path("trend").get(2).path("awardedPoints").asLong()).isZero();
        assertThat(call(get("/api/me/reports"+range),other.resident(),null,200).path("awardedPoints").asLong()).isZero();
        call(get("/api/me/reports"+range+"&membershipId="+f.membership()),other.resident(),null,404);
        call(get(base+"/reports?from=2026-02-03&to=2026-01-01"),f.owner(),null,400);
        var csv=mvc.perform(get(base+"/exports/orders"+range).header("Authorization",f.owner().token())).andReturn().getResponse();
        assertThat(csv.getStatus()).isEqualTo(200);
        assertThat(new String(csv.getContentAsByteArray(),java.nio.charset.StandardCharsets.UTF_8)).startsWith("\uFEFF").contains("\"'=危险,\"\"杯\"\"\n中文\"");
        var ledgerCsv=mvc.perform(get(base+"/exports/ledger").header("Authorization",f.owner().token())).andReturn().getResponse();
        assertThat(new String(ledgerCsv.getContentAsByteArray(),java.nio.charset.StandardCharsets.UTF_8)).contains(",-10,");
    }
    @Test void scopedReportsExportsNoticesAndAudit() throws Exception {
        var f=fixture(false);String base="/api/admin/communities/"+f.source();
        var report=call(get(base+"/reports?from=2026-01-01&to=2026-01-03"),f.owner(),null,200);
        assertThat(report.path("memberCount").asInt()).isEqualTo(1);
        assertThat(report.path("awardedPoints").asLong()).isZero();
        assertThat(report.path("trend").size()).isEqualTo(3);
        call(get(base+"/reports"),f.targetOwner(),null,403);
        call(get(base+"/exports/orders"),f.targetOwner(),null,403);
        call(get(base+"/exports/ledger"),f.targetOwner(),null,403);
        call(get(base+"/operation-logs"),f.targetOwner(),null,403);
        long id=call(post(base+"/announcements"),f.owner(),Map.of("title","节能公告","content","请绿色出行"),201).path("id").asLong();
        assertThat(call(get("/api/me/announcements"),f.resident(),null,200).size()).isZero();
        call(post(base+"/announcements/"+id+"/publish"),f.owner(),null,204);
        assertThat(call(get("/api/me/announcements"),f.resident(),null,200).get(0).path("title").asText()).isEqualTo("节能公告");
        call(put("/api/admin/communities/"+f.target()+"/announcements/"+id),f.targetOwner(),Map.of("title","盗改","content","不可"),404);
        assertThat(call(get("/api/me/announcements"),f.targetOwner(),null,200).size()).isZero();
        var logs=call(get(base+"/operation-logs"),f.owner(),null,200);
        assertThat(logs.toString()).contains("ANNOUNCEMENT_PUBLISH","actorId","createdAt");
        assertThat(logs.toString()).doesNotContain("password","token","请绿色出行");
        call(delete(base+"/announcements/"+id),f.owner(),null,204);
        assertThat(call(get("/api/me/announcements"),f.resident(),null,200).size()).isZero();
    }
}
