package cn.community.carbon.reward;

import cn.community.carbon.auth.AccountService;
import com.fasterxml.jackson.databind.*;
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
class RedemptionIT {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired AccountService accounts;
    @Autowired javax.sql.DataSource dataSource;
    record User(long id,String token) {}
    record Fixture(User admin,User resident,long community,long membership) {}
    User user() throws Exception {
        String name="rw"+UUID.randomUUID(),password=UUID.randomUUID().toString();
        long id=accounts.register(name,password).id();
        return new User(id,"Bearer "+call(post("/api/sessions"),null,Map.of("username",name,"password",password),200).path("token").asText());
    }
    JsonNode call(MockHttpServletRequestBuilder request,User actor,Object body,int expected) throws Exception {
        if(actor!=null) request.header("Authorization",actor.token());
        if(body!=null) request.contentType("application/json").content(json.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
        return response.getContentAsByteArray().length==0?json.nullNode():json.readTree(response.getContentAsByteArray());
    }
    Fixture fixture(long balance) throws Exception {
        var admin=user();var resident=user();String name="兑换社区"+UUID.randomUUID();
        db.update("INSERT INTO community_application(applicant_id,name,description,contact,status) VALUES(?,?,'测试','办公室','APPROVED')",admin.id(),name);
        db.update("INSERT INTO community(application_id,owner_id,name,description,contact) SELECT id,applicant_id,name,description,contact FROM community_application WHERE name=?",name);
        long community=db.queryForObject("SELECT id FROM community WHERE name=?",Long.class,name);
        db.update("INSERT INTO community_admin VALUES(?,?)",community,admin.id());
        join(resident,community,balance);
        long member=db.queryForObject("SELECT membership_id FROM resident_affiliation WHERE account_id=?",Long.class,resident.id());
        return new Fixture(admin,resident,community,member);
    }
    void join(User resident,long community,long balance) {
        db.update("INSERT INTO membership(account_id,community_id) VALUES(?,?)",resident.id(),community);
        long member=db.queryForObject("SELECT id FROM membership WHERE active_account=?",Long.class,resident.id());
        db.update("INSERT INTO membership_ledger(membership_id,balance) VALUES(?,?)",member,balance);
        db.update("UPDATE resident_affiliation SET membership_id=? WHERE account_id=?",member,resident.id());
    }
    String rewards(Fixture f) { return "/api/admin/communities/"+f.community()+"/rewards"; }
    String orders(Fixture f) { return "/api/admin/communities/"+f.community()+"/orders"; }
    Map<String,Object> rewardBody(long points,long stock,boolean shelf) {
        return Map.of("name","环保杯","description","实物奖品","points",points,"stock",stock,"onShelf",shelf,"instructions","工作日凭订单到办公室领取");
    }
    long reward(Fixture f,long points,long stock,boolean shelf) throws Exception {
        return call(post(rewards(f)),f.admin(),rewardBody(points,stock,shelf),201).path("id").asLong();
    }
    Map<String,Object> editBody(long points,long stock,boolean shelf,long expectedStock) {
        var body=new HashMap<>(rewardBody(points,stock,shelf));body.put("expectedStock",expectedStock);return body;
    }
    JsonNode redeem(Fixture f,long reward,String request,int status) throws Exception {
        return call(post("/api/orders"),f.resident(),Map.of("rewardId",reward,"requestId",request),status);
    }
    JsonNode transition(Fixture f,long id,String action,Object body,int status) throws Exception {
        return call(post(orders(f)+"/"+id+"/"+action),f.admin(),body,status);
    }
    long balance(Fixture f) { return db.queryForObject("SELECT balance FROM membership_ledger WHERE membership_id=?",Long.class,f.membership()); }
    long stock(long reward) { return db.queryForObject("SELECT stock FROM reward WHERE id=?",Long.class,reward); }

    @Test void snapshotsSurviveEditsAndRetryAfterCancellationAndCommunityChange() throws Exception {
        var f=fixture(100);long reward=reward(f,30,2,true);String request=UUID.randomUUID().toString();
        var order=redeem(f,reward,request,201);long id=order.path("id").asLong();
        call(put(rewards(f)+"/"+reward),f.admin(),editBody(70,1,false,1),200);
        transition(f,id,"cancel",Map.of("reason","居民申请退回"),200);
        transition(f,id,"cancel",Map.of("reason","居民申请退回"),200);
        assertThat(balance(f)).isEqualTo(100);assertThat(stock(reward)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM points_ledger WHERE source_id=? AND source_type IN ('REDEMPTION','REDEMPTION_REFUND')",Long.class,id)).isEqualTo(2);
        var other=fixture(0);
        db.update("UPDATE membership SET ended_at=CURRENT_TIMESTAMP WHERE id=?",f.membership());
        join(f.resident(),other.community(),0);
        var retry=redeem(f,reward,request,201);
        assertThat(retry.path("id").asLong()).isEqualTo(id);
        assertThat(retry.path("status").asText()).isEqualTo("CANCELLED");
        assertThat(retry.path("points").asLong()).isEqualTo(30);
        assertThat(retry.path("instructions").asText()).isEqualTo("工作日凭订单到办公室领取");
        assertThat(call(get("/api/me/orders/"+id),f.resident(),null,200).path("history")).hasSize(2);
        assertThat(call(get("/api/me/orders"),f.resident(),null,200)).hasSize(1);
        redeem(f,reward,UUID.randomUUID().toString(),404);
        redeem(f,reward+1,request,409);
    }

    @Test void independentConnectionsCompeteForLastStockAndOnlyOneOrderSucceeds() throws Exception {
        var f=fixture(100);var second=user();join(second,f.community(),100);
        long reward=reward(f,30,1,true);
        var start=new CountDownLatch(1);
        try(var lock=dataSource.getConnection();var pool=Executors.newFixedThreadPool(2)) {
            lock.setAutoCommit(false);
            try(var statement=lock.prepareStatement("SELECT id FROM reward WHERE id=? FOR UPDATE")) {
                statement.setLong(1,reward);try(var result=statement.executeQuery()) { assertThat(result.next()).isTrue(); }
            }
            Callable<Integer> first=()->{start.await();return mvc.perform(post("/api/orders").header("Authorization",f.resident().token()).contentType("application/json").content(json.writeValueAsBytes(Map.of("rewardId",reward,"requestId",UUID.randomUUID().toString())))).andReturn().getResponse().getStatus();};
            Callable<Integer> next=()->{start.await();return mvc.perform(post("/api/orders").header("Authorization",second.token()).contentType("application/json").content(json.writeValueAsBytes(Map.of("rewardId",reward,"requestId",UUID.randomUUID().toString())))).andReturn().getResponse().getStatus();};
            var a=pool.submit(first);var b=pool.submit(next);start.countDown();
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10),waiting=0;
                while(System.nanoTime()<deadline) {
                    waiting=db.queryForList("SHOW FULL PROCESSLIST").stream().map(row->Objects.toString(row.get("Info"),"")).filter(sql->sql.contains("FROM reward")&&sql.contains("FOR UPDATE")).count();
                    if(waiting>=2) break;Thread.sleep(20);
                }
                assertThat(waiting).as("two independent transactions wait on final stock").isGreaterThanOrEqualTo(2);
            } finally { lock.rollback(); }
            assertThat(List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(201,409);
        }
        assertThat(stock(reward)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM reward_order WHERE reward_id=?",Long.class,reward)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT SUM(balance) FROM membership_ledger WHERE membership_id IN (?,(SELECT membership_id FROM resident_affiliation WHERE account_id=?))",Long.class,f.membership(),second.id())).isEqualTo(170);
    }

    @Test void stockAndBalanceFailuresHaveNoSideEffectsAndStrictIntegersRejectQuantity() throws Exception {
        var f=fixture(20);long expensive=reward(f,30,1,true),off=reward(f,10,1,false),empty=reward(f,10,0,true);
        for(long id:List.of(expensive,off,empty)) redeem(f,id,UUID.randomUUID().toString(),409);
        assertThat(balance(f)).isEqualTo(20);assertThat(stock(expensive)).isEqualTo(1);
        assertThat(call(get("/api/me/orders"),f.resident(),null,200)).isEmpty();
        for(Object value:List.of(1.5,"1",true)) {
            var body=new HashMap<>(rewardBody(10,1,true));body.put("points",value);
            call(post(rewards(f)),f.admin(),body,400);
            call(post("/api/orders"),f.resident(),Map.of("rewardId",value,"requestId","invalid"),400);
        }
        call(post("/api/orders"),f.resident(),Map.of("rewardId",expensive,"requestId","invalid","quantity",2),400);
        call(post(rewards(f)),f.admin(),rewardBody(0,1,true),400);
        call(post(rewards(f)),f.admin(),rewardBody(1,-1,true),400);
    }

    @Test void reviewIssueAndCancellationValidateStateScopeAndRecordOperators() throws Exception {
        var f=fixture(100);long reward=reward(f,20,3,true);
        long id=redeem(f,reward,"issue",201).path("id").asLong();
        transition(f,id,"issue",null,409);
        transition(f,id,"decision",Map.of("approved",true),200);
        transition(f,id,"decision",Map.of("approved",true),200);
        transition(f,id,"issue",null,200);transition(f,id,"issue",null,200);
        transition(f,id,"cancel",Map.of("reason","已经领取"),409);
        transition(f,id,"decision",Map.of("approved",false,"reason","迟到驳回"),409);
        var detail=call(get(orders(f)+"/"+id),f.admin(),null,200);
        assertThat(detail.path("status").asText()).isEqualTo("COMPLETED");
        assertThat(detail.path("history")).hasSize(3);
        assertThat(detail.path("history").get(1).path("operatorId").asLong()).isEqualTo(f.admin().id());
        long rejected=redeem(f,reward,"reject",201).path("id").asLong();
        transition(f,rejected,"decision",Map.of("approved",false,"reason"," "),400);
        transition(f,rejected,"decision",Map.of("approved",false,"reason","资格不符"),200);
        transition(f,rejected,"decision",Map.of("approved",false,"reason","资格不符"),200);
        assertThat(balance(f)).isEqualTo(80);assertThat(stock(reward)).isEqualTo(2);
        long cancel=redeem(f,reward,"cancel-ready",201).path("id").asLong();
        transition(f,cancel,"decision",Map.of("approved",true),200);
        transition(f,cancel,"cancel",Map.of("reason"," "),400);
        transition(f,cancel,"cancel",Map.of("reason","不便领取"),200);
        assertThat(balance(f)).isEqualTo(80);
        var other=fixture(100);
        call(post(orders(f)+"/"+id+"/issue"),other.admin(),null,403);
        call(get(orders(other)+"/"+id),other.admin(),null,404);
        call(get("/api/me/orders/"+id),other.resident(),null,404);
        call(get(rewards(f)),other.admin(),null,403);
        assertThat(call(get("/api/me/rewards"),other.resident(),null,200)).isEmpty();
    }

    @Test void rewardImagesAreValidatedPrivateAndEditableOnlyInTheirCommunity() throws Exception {
        var f=fixture(100);long reward=reward(f,20,1,true);var other=fixture(100);
        var bytes=new java.io.ByteArrayOutputStream();javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2,2,1),"png",bytes);
        String path=rewards(f)+"/"+reward+"/image";
        call(multipart(path).file(new org.springframework.mock.web.MockMultipartFile("file","image.png","image/png",bytes.toByteArray())),f.admin(),null,204);
        var response=mvc.perform(get("/api/rewards/"+reward+"/image").header("Authorization",f.resident().token())).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);assertThat(response.getContentAsByteArray()).isEqualTo(bytes.toByteArray());
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        call(get("/api/rewards/"+reward+"/image"),other.resident(),null,403);
        call(get("/api/rewards/"+reward+"/image"),null,null,401);
        call(multipart(path).file(new org.springframework.mock.web.MockMultipartFile("file","bad.png","image/png",new byte[]{1,2})),f.admin(),null,400);
        call(put(rewards(f)+"/"+reward),other.admin(),editBody(20,1,false,1),403);
        var catalog=call(get("/api/me/rewards"),f.resident(),null,200);
        assertThat(catalog).hasSize(1);assertThat(catalog.get(0).path("hasImage").asBoolean()).isTrue();
        call(put(rewards(f)+"/"+reward),f.admin(),editBody(20,1,false,1),200);
        assertThat(call(get("/api/me/rewards"),f.resident(),null,200)).isEmpty();
    }

    @Test void waitingDuplicateRequestsReturnOneCommittedOrderAndConcurrentCancelRefundsOnce() throws Exception {
        var f=fixture(100);long reward=reward(f,20,2,true);
        List<JsonNode> results=behindResidentLock(f,()->redeem(f,reward,"lost-response",201));
        long id=results.getFirst().path("id").asLong();
        assertThat(results.get(1).path("id").asLong()).isEqualTo(id);
        for(var result:results) assertThat(result.path("rewardName").asText()).isEqualTo("环保杯");
        assertThat(balance(f)).isEqualTo(80);assertThat(stock(reward)).isEqualTo(1);
        for(var result:behindResidentLock(f,()->transition(f,id,"cancel",Map.of("reason","重复点击退回"),200))) {
            assertThat(result.path("status").asText()).isEqualTo("CANCELLED");
            assertThat(result.path("history")).hasSize(2);
        }
        assertThat(balance(f)).isEqualTo(100);assertThat(stock(reward)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM points_ledger WHERE source_id=? AND source_type='REDEMPTION_REFUND'",Long.class,id)).isEqualTo(1);
    }
    List<JsonNode> behindResidentLock(Fixture f,Callable<JsonNode> request) throws Exception {
        try(var lock=dataSource.getConnection();var pool=Executors.newFixedThreadPool(2)) {
            lock.setAutoCommit(false);
            try(var statement=lock.prepareStatement("SELECT account_id FROM resident_affiliation WHERE account_id=? FOR UPDATE")) {
                statement.setLong(1,f.resident().id());try(var result=statement.executeQuery()) { assertThat(result.next()).isTrue(); }
            }
            var a=pool.submit(request);var b=pool.submit(request);
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10),waiting=0;
                while(System.nanoTime()<deadline) {
                    waiting=db.queryForList("SHOW FULL PROCESSLIST").stream().map(row->Objects.toString(row.get("Info"),"")).filter(sql->sql.contains("resident_affiliation")&&sql.contains("FOR UPDATE")).count();
                    if(waiting>=2) break;Thread.sleep(20);
                }
                assertThat(waiting).as("two requests reached affiliation lock").isGreaterThanOrEqualTo(2);
            } finally { lock.rollback(); }
            return List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS));
        }
    }

    @Test void staleRewardEditsCannotOverwriteStockAndShelfActionPreservesStock() throws Exception {
        var f=fixture(100);long reward=reward(f,20,2,true);
        redeem(f,reward,"stock-changed",201);
        call(put(rewards(f)+"/"+reward),f.admin(),editBody(99,4,false,2),409);
        assertThat(stock(reward)).isEqualTo(1);
        assertThat(call(get(rewards(f)),f.admin(),null,200).get(0).path("points").asLong()).isEqualTo(20);
        call(put(rewards(f)+"/"+reward),f.admin(),rewardBody(20,1,false),400);
        call(post(rewards(f)+"/"+reward+"/shelf"),f.admin(),Map.of("onShelf",false),204);
        assertThat(stock(reward)).isEqualTo(1);
        redeem(f,reward,"off-after-stock-changed",409);
        call(put(rewards(f)+"/"+reward),f.admin(),editBody(30,4,false,1),200);
        assertThat(stock(reward)).isEqualTo(4);
        var other=fixture(0);
        call(post(rewards(f)+"/"+reward+"/shelf"),other.admin(),Map.of("onShelf",true),403);
        call(post(rewards(f)+"/"+reward+"/shelf"),f.admin(),Map.of("onShelf",1),400);
    }

    @Test void independentOrderApprovalsBySameAdministratorDoNotUpgradeAccountLocks() throws Exception {
        var f=fixture(100);var second=user();join(second,f.community(),100);
        long reward=reward(f,20,2,true);
        long firstOrder=redeem(f,reward,"first-independent",201).path("id").asLong();
        var next=new Fixture(f.admin(),second,f.community(),db.queryForObject("SELECT membership_id FROM resident_affiliation WHERE account_id=?",Long.class,second.id()));
        long secondOrder=redeem(next,reward,"second-independent",201).path("id").asLong();
        try(var lock=dataSource.getConnection();var pool=Executors.newFixedThreadPool(2)) {
            lock.setAutoCommit(false);
            // Foreign-key checks and current shared reads are compatible with this
            // guard. An unnecessary operator-account exclusive upgrade cannot finish.
            try(var statement=lock.prepareStatement("SELECT id FROM carbon_account WHERE id=? FOR SHARE")) {
                statement.setLong(1,f.admin().id());try(var result=statement.executeQuery()) { assertThat(result.next()).isTrue(); }
            }
            var a=pool.submit(()->transition(f,firstOrder,"decision",Map.of("approved",true),200));
            var b=pool.submit(()->transition(f,secondOrder,"decision",Map.of("approved",true),200));
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                List<Map<String,Object>> blocked=List.of();
                while(System.nanoTime()<deadline && !(a.isDone() && b.isDone())) {
                    blocked=db.queryForList("SHOW FULL PROCESSLIST").stream()
                        .filter(row->Objects.toString(row.get("Info"),"").contains("reward_order_history"))
                        .map(row->Map.<String,Object>of("state",Objects.toString(row.get("State"),""),"sql",Objects.toString(row.get("Info"),""))).toList();
                    Thread.sleep(20);
                }
                assertThat(a.isDone() && b.isDone()).as("both approvals finish while operator account remains shared-locked; blocked queries: %s",blocked).isTrue();
            } finally { lock.rollback(); }
            for(var result:List.of(a.get(15,TimeUnit.SECONDS),b.get(15,TimeUnit.SECONDS))) {
                assertThat(result.path("status").asText()).isEqualTo("READY");
                assertThat(result.path("history")).hasSize(2);
                assertThat(result.path("history").get(1).path("operatorId").asLong()).isEqualTo(f.admin().id());
            }
        }
        assertThat(call(get(orders(f)),f.admin(),null,200)).allSatisfy(order->assertThat(order.path("status").asText()).isEqualTo("READY"));
    }
}
