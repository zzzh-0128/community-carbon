package cn.community.carbon.membership;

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
class TransferIT {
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
    String transfer(long target) { return "/api/communities/"+target+"/transfer-applications"; }
    String decision(long target,long id) { return "/api/admin/communities/"+target+"/member-applications/"+id+"/decision"; }
    long apply(Fixture f) throws Exception { return call(post(transfer(f.target())),f.resident(),null,201).path("id").asLong(); }
    void approve(Fixture f,long id,int expected) throws Exception { call(post(decision(f.target(),id)),f.targetOwner(),Map.of("approved",true),expected); }
    long reward(Fixture f) { return rewards.saveReward(f.owner().id(),f.source(),null,new RedemptionService.Reward("杯子","实物",10,10,true,"办公室领取",null)).get("id"); }
    long event(Fixture f) {
        long rule=activities.saveRule(f.owner().id(),f.source(),null,new ActivityService.Rule("步行","公里",BigDecimal.ONE,"测试系数",1,BigDecimal.ONE,20,100));
        var now=LocalDateTime.now(ActivityService.BEIJING);
        return activities.saveEvent(f.owner().id(),f.source(),null,new ActivityService.Event("步行活动","绿色出行",now.minusDays(1),now.plusDays(2),now.plusDays(1),"照片",rule));
    }
    @Test void previewRejectWithdrawAndOpenItemsKeepOriginalMembership() throws Exception {
        var f=fixture(false);long event=event(f);activities.enroll(f.resident().id(),event);
        long claim=claims.submit(f.resident().id(),event,BigDecimal.ONE,LocalDate.now(ActivityService.BEIJING),new ClaimImage("image/png",new byte[]{1}));
        var preview=call(get(transfer(f.target())+"/preview"),f.resident(),null,200);
        assertThat(preview.path("balance").asLong()).isEqualTo(100);
        assertThat(preview.path("pendingClaims").asLong()).isEqualTo(1);
        assertThat(preview.path("canApply").asBoolean()).isFalse();
        call(post(transfer(f.target())),f.resident(),null,409);
        claims.withdraw(f.resident().id(),claim);
        long reward=reward(f);long order=((Number)rewards.redeem(f.resident().id(),reward,"before-apply").get("id")).longValue();
        call(post(transfer(f.target())),f.resident(),null,409);
        rewards.transition(f.owner().id(),f.source(),order,"READY",null);
        assertThat(call(get(transfer(f.target())+"/preview"),f.resident(),null,200).path("openOrders").asLong()).isEqualTo(1);
        call(post(transfer(f.target())),f.resident(),null,409);
        rewards.transition(f.owner().id(),f.source(),order,"CANCELLED","结清");
        call(post(transfer(f.source())),f.resident(),null,409);
        long id=apply(f);call(post(transfer(f.target())),f.resident(),null,409);
        call(post("/api/communities/"+f.target()+"/member-applications"),f.resident(),null,409);
        call(post(decision(f.target(),id)),f.owner(),Map.of("approved",true),403);
        call(post(decision(f.target(),id)),f.targetOwner(),Map.of("approved",false,"reason","地址待核实"),200);
        assertThat(members.current(f.resident().id()).get("membershipId")).isEqualTo(f.membership());
        id=apply(f);call(delete("/api/me/member-applications/"+id),f.resident(),null,204);
        assertThat(members.current(f.resident().id()).get("membershipId")).isEqualTo(f.membership());
    }
    @Test void approvalRechecksNewOrdersAndClaimsThenRoundTripCreatesThreeIndependentLedgers() throws Exception {
        var f=fixture(false);long event=event(f);long enrollment=activities.enroll(f.resident().id(),event);long reward=reward(f);long id=apply(f);
        long claim=claims.submit(f.resident().id(),event,BigDecimal.ONE,LocalDate.now(ActivityService.BEIJING),new ClaimImage("image/png",new byte[]{1}));
        approve(f,id,409);claims.withdraw(f.resident().id(),claim);
        long order=((Number)rewards.redeem(f.resident().id(),reward,"new-order").get("id")).longValue();
        approve(f,id,409);rewards.transition(f.owner().id(),f.source(),order,"CANCELLED","迁移前结清");
        members.setAdmin(f.owner().id(),f.source(),f.resident().id(),true);
        approve(f,id,200);approve(f,id,409);
        assertThat(members.current(f.resident().id()).get("balance")).isEqualTo(0L);
        assertThat(db.queryForObject("SELECT status FROM activity_enrollment WHERE id=?",String.class,enrollment)).isEqualTo("CANCELLED");
        call(get("/api/admin/communities/"+f.source()+"/members"),f.resident(),null,403);
        assertThatThrownBy(()->ledger.adjust(f.owner().id(),f.source(),f.membership(),1,"旧账写入",UUID.randomUUID().toString())).hasMessageContaining("409");
        call(post("/api/orders"),f.resident(),Map.of("rewardId",reward,"requestId","old-reward"),404);
        call(get("/api/me/orders/"+order),f.resident(),null,200);
        long back=call(post(transfer(f.source())),f.resident(),null,201).path("id").asLong();
        call(post(decision(f.source(),back)),f.owner(),Map.of("approved",true),200);
        var history=call(get("/api/me/ledger"),f.resident(),null,200);
        assertThat(history.path("accounts")).hasSize(3);
        assertThat(history.path("accounts").get(0).path("balance").asLong()).isZero();
        assertThat(history.path("accounts").get(2).path("balance").asLong()).isEqualTo(100);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM membership WHERE active_account=?",Long.class,f.resident().id())).isEqualTo(1);
    }
    @Test void returningToCommunityRetainsPriorDailyQuotaAndHistoricalProof() throws Exception {
        var f=fixture(false);long event=event(f);activities.enroll(f.resident().id(),event);
        long first=claims.submit(f.resident().id(),event,BigDecimal.TEN,LocalDate.now(ActivityService.BEIJING),new ClaimImage("image/png",new byte[]{1}));
        assertThat(((Number)awards.decide(f.owner().id(),first,true,null).get("awardedPoints")).longValue()).isEqualTo(11);
        approve(f,apply(f),200);
        long back=call(post(transfer(f.source())),f.resident(),null,201).path("id").asLong();
        call(post(decision(f.source(),back)),f.owner(),Map.of("approved",true),200);
        activities.enroll(f.resident().id(),event);
        long second=claims.submit(f.resident().id(),event,BigDecimal.TEN,LocalDate.now(ActivityService.BEIJING),new ClaimImage("image/png",new byte[]{2}));
        assertThat(((Number)awards.decide(f.owner().id(),second,true,null).get("awardedPoints")).longValue()).isEqualTo(9);
        assertThat(members.current(f.resident().id()).get("balance")).isEqualTo(9L);
        long proof=((Number)claims.mine(f.resident().id()).stream().filter(c->((Number)c.get("id")).longValue()==first).findFirst().orElseThrow().get("proofId")).longValue();
        assertThat(claims.proof(f.resident().id(),proof).content()).containsExactly((byte)1);
    }
    @Test void ownerAdministrativeIdentitySurvivesResidentTransfer() throws Exception {
        var f=fixture(true);approve(f,apply(f),200);
        call(get("/api/admin/communities/"+f.source()+"/members"),f.owner(),null,200);
    }
    @Test void approvalAndNewRedemptionSerializeOnAffiliationWithoutStrandedOldOrder() throws Exception {
        var f=fixture(false);long reward=reward(f);long id=apply(f);
        try(var lock=dataSource.getConnection();var pool=Executors.newFixedThreadPool(2)) {
            lock.setAutoCommit(false);
            try(var statement=lock.prepareStatement("SELECT account_id FROM resident_affiliation WHERE account_id=? FOR UPDATE")) {
                statement.setLong(1,f.resident().id());try(var result=statement.executeQuery()) { assertThat(result.next()).isTrue(); }
            }
            var a=pool.submit(()->mvc.perform(post(decision(f.target(),id)).header("Authorization",f.targetOwner().token()).contentType("application/json").content("{\"approved\":true}")).andReturn().getResponse().getStatus());
            var b=pool.submit(()->mvc.perform(post("/api/orders").header("Authorization",f.resident().token()).contentType("application/json").content(json.writeValueAsBytes(Map.of("rewardId",reward,"requestId","race")))).andReturn().getResponse().getStatus());
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10),waiting=0;
                while(System.nanoTime()<deadline) {
                    waiting=db.queryForList("SHOW FULL PROCESSLIST").stream().map(row->Objects.toString(row.get("Info"),"")).filter(sql->sql.contains("resident_affiliation")&&sql.contains("FOR UPDATE")).count();
                    if(waiting>=2) break;Thread.sleep(20);
                }
                assertThat(waiting).isGreaterThanOrEqualTo(2);
            } finally { lock.rollback(); }
            int approval=a.get(20,TimeUnit.SECONDS),redemption=b.get(20,TimeUnit.SECONDS);
            assertThat((approval==200 && redemption==404) || (approval==409 && redemption==201)).as("approval=%s redemption=%s",approval,redemption).isTrue();
            long activeCommunity=((Number)members.current(f.resident().id()).get("communityId")).longValue();
            long open=db.queryForObject("SELECT COUNT(*) FROM reward_order WHERE account_id=? AND community_id=? AND status IN ('PENDING','READY')",Long.class,f.resident().id(),f.source());
            assertThat(activeCommunity==f.source() || open==0).isTrue();
        }
    }
    private void awaitAffiliationWaiters(long expected) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10),waiting=0;
        while(System.nanoTime()<deadline) {
            waiting=db.queryForList("SHOW FULL PROCESSLIST").stream().map(row->Objects.toString(row.get("Info"),"")).filter(sql->sql.contains("resident_affiliation")&&sql.contains("FOR UPDATE")).count();
            if(waiting>=expected) break;Thread.sleep(20);
        }
        assertThat(waiting).as("requests waiting on resident affiliation").isGreaterThanOrEqualTo(expected);
    }
    @Test void targetRoleGrantAndTransferUseSameLockOrderAndCheckMembershipAfterWaiting() throws Exception {
        var f=fixture(false);long id=apply(f);
        try(var lock=dataSource.getConnection();var pool=Executors.newFixedThreadPool(2)) {
            lock.setAutoCommit(false);
            try(var statement=lock.prepareStatement("SELECT account_id FROM resident_affiliation WHERE account_id=? FOR UPDATE")) {
                statement.setLong(1,f.resident().id());try(var result=statement.executeQuery()) { assertThat(result.next()).isTrue(); }
            }
            var approval=pool.submit(()->mvc.perform(post(decision(f.target(),id)).header("Authorization",f.targetOwner().token()).contentType("application/json").content("{\"approved\":true}")).andReturn().getResponse().getStatus());
            Future<Integer> grant;
            try {
                awaitAffiliationWaiters(1);
                grant=pool.submit(()->mvc.perform(put("/api/admin/communities/"+f.target()+"/administrators/"+f.resident().id()).header("Authorization",f.targetOwner().token())).andReturn().getResponse().getStatus());
                awaitAffiliationWaiters(2);
            } finally { lock.rollback(); }
            assertThat(approval.get(20,TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(grant.get(20,TimeUnit.SECONDS)).isEqualTo(204);
            assertThat(communities.managed(f.resident().id())).anySatisfy(c->assertThat(((Number)c.get("id")).longValue()).isEqualTo(f.target()));
        }
    }
}
