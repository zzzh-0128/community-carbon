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
        var neighbor=user(false);
        members.decide(f.owner().id(),f.source(),members.apply(neighbor.id(),f.source()),true,null);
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
        var personal=call(get("/api/me/reports"+range),f.resident(),null,200);
        assertThat(personal.path("awardedPoints").asLong()).isEqualTo(5);
        var neighborReport=call(get("/api/me/reports"+range),neighbor,null,200);
        assertThat(neighborReport.path("awardedPoints").asLong()).isZero();
        assertThat(neighborReport.path("orderCount").asLong()).isZero();
        call(get("/api/me/reports"+range+"&membershipId="+f.membership()),neighbor,null,404);
        call(get(base+"/reports?from=2026-02-03&to=2026-01-01"),f.owner(),null,400);
        var csv=mvc.perform(get(base+"/exports/orders"+range).header("Authorization",f.owner().token())).andReturn().getResponse();
        assertThat(csv.getStatus()).isEqualTo(200);
        assertThat(new String(csv.getContentAsByteArray(),java.nio.charset.StandardCharsets.UTF_8)).startsWith("\uFEFF").contains("\"'=危险,\"\"杯\"\"\n中文\"");
        var ledgerCsv=mvc.perform(get(base+"/exports/ledger"+range).header("Authorization",f.owner().token())).andReturn().getResponse();
        assertThat(new String(ledgerCsv.getContentAsByteArray(),java.nio.charset.StandardCharsets.UTF_8)).contains(",-10,");
        var ledgerRows=csvRows(ledgerCsv.getContentAsByteArray());var orderRows=csvRows(csv.getContentAsByteArray());
        assertThat(ledgerRows.getFirst()).containsKey("sourceId");
        assertThat(ledgerRows.stream().filter(x->x.get("sourceType").equals("CLAIM")).mapToLong(x->Long.parseLong(x.get("delta"))).sum()).isEqualTo(r.path("awardedPoints").asLong());
        assertThat(ledgerRows.stream().filter(x->x.get("sourceType").equals("CLAIM")).map(x->x.get("sourceId")).toList()).containsExactly(String.valueOf(claim));
        for(var order:orderRows) {
            String id=order.get("id");
            var entries=ledgerRows.stream().filter(x->id.equals(x.get("sourceId"))&&x.get("sourceType").startsWith("REDEMPTION")).toList();
            assertThat(entries.stream().filter(x->x.get("sourceType").equals("REDEMPTION")).count()).isEqualTo(1);
            assertThat(entries.stream().mapToLong(x->Long.parseLong(x.get("delta"))).sum()).isEqualTo(order.get("status").equals("COMPLETED")?-10:0);
        }
        assertThat(orderRows.stream().filter(x->x.get("status").equals("COMPLETED")).count()).isEqualTo(r.path("completedOrders").asLong());
        assertThat(orderRows.stream().filter(x->x.get("status").equals("CANCELLED")).count()).isEqualTo(r.path("cancelledOrders").asLong());
    }
    // Parse RFC-style quoted fields, including embedded commas, quotes and newlines.
    List<Map<String,String>> csvRows(byte[] bytes) {
        String text=new String(bytes,java.nio.charset.StandardCharsets.UTF_8).replaceFirst("^\\uFEFF","");
        List<List<String>> rows=new ArrayList<>();List<String> row=new ArrayList<>();StringBuilder field=new StringBuilder();boolean quoted=false;
        for(int i=0;i<text.length();i++) {
            char ch=text.charAt(i);
            if(ch=='"') {if(quoted&&i+1<text.length()&&text.charAt(i+1)=='"'){field.append('"');i++;}else quoted=!quoted;}
            else if(!quoted&&ch==','){row.add(field.toString());field.setLength(0);}
            else if(!quoted&&ch=='\n'){row.add(field.toString());rows.add(row);row=new ArrayList<>();field.setLength(0);}
            else if(quoted||ch!='\r')field.append(ch);
        }
        List<Map<String,String>> result=new ArrayList<>();
        for(int i=1;i<rows.size();i++){Map<String,String> entry=new LinkedHashMap<>();for(int j=0;j<rows.getFirst().size();j++)entry.put(rows.getFirst().get(j),rows.get(i).get(j));result.add(entry);}
        return result;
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
