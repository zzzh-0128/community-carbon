package cn.community.carbon.community;

import cn.community.carbon.auth.AccountService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class CommunityIT {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountService accounts;
    record User(long id, String token) {}
    User user(boolean platform) throws Exception {
        String name = "u" + UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        if (platform) accounts.bootstrapAdmin(name, password);
        else accounts.register(name, password);
        String token = call(post("/api/sessions"), null, Map.of("username",name,"password",password),200).get("token").asText();
        return new User(accounts.authenticate(name,password), "Bearer " + token);
    }
    JsonNode call(MockHttpServletRequestBuilder req, User user, Object body, int expected) throws Exception {
        if (user != null) req.header("Authorization",user.token());
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        var response = mvc.perform(req).andReturn().getResponse();
        assertThat(response.getStatus()).as(req.toString()).isEqualTo(expected);
        return json.readTree(response.getContentAsByteArray());
    }
    static final String SUBMIT = "/api/community-applications";
    static final String REVIEW = "/api/platform/community-applications";
    static final String ME = "/api/me/membership";
    Map<String,String> details() { return Map.of("name","社区"+UUID.randomUUID(),"description","街区居民自治组织","contact","办公室 12345678"); }
    long open(User owner, User platform, Map<String,String> details) throws Exception {
        long id = call(post(SUBMIT),owner,details,201).get("id").asLong();
        return call(post(REVIEW+"/"+id+"/decision"),platform,Map.of("approved",true),200).get("communityId").asLong();
    }
    String admin(long community) { return "/api/admin/communities/"+community; }
    @Test void onboardingSupportsReapplicationAndLimitsAdministratorScope() throws Exception {
        User platform=user(true), owner=user(false), outsider=user(false);
        var details=details();
        long first=call(post(SUBMIT),owner,details,201).get("id").asLong();
        var reject=post(REVIEW+"/"+first+"/decision");
        call(reject,outsider,Map.of("approved",true),403);
        call(post(REVIEW+"/"+first+"/decision"),platform,Map.of("approved",false,"reason","请补充信息"),200);
        assertThat(call(get(SUBMIT),owner,null,200).get(0).get("reason").asText()).isEqualTo("请补充信息");
        long community=open(owner,platform,details);
        call(get(admin(community)+"/member-applications"),owner,null,200);
        call(get(admin(community)+"/member-applications"),outsider,null,403);
        call(get(REVIEW),owner,null,403);
        call(get("/api/communities"),null,null,401);
    }

    @Test void concurrentJoinAndScopedReviewCreateOnlyOneMembershipAndLedger() throws Exception {
        User platform=user(true), a=user(false), b=user(false), member=user(false);
        long ca=open(a,platform,details()), cb=open(b,platform,details());
        var start=new CountDownLatch(1);
        var pool=Executors.newFixedThreadPool(2);
        try {
            var attempts=java.util.stream.LongStream.of(ca,cb).mapToObj(c -> pool.submit(() -> {
                start.await();
                return mvc.perform(post("/api/communities/"+c+"/member-applications").header("Authorization",member.token()))
                    .andReturn().getResponse().getStatus();
            })).toList();
            start.countDown();
            assertThat(java.util.List.of(attempts.get(0).get(20,TimeUnit.SECONDS),attempts.get(1).get(20,TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(201,409);
        } finally { pool.shutdownNow(); }
        JsonNode awaiting=call(get(ME),member,null,200);
        assertThat(awaiting.get("membershipId").isNull()).isTrue();
        assertThat(awaiting.get("communityId").isNull()).isTrue();
        assertThat(awaiting.get("balance").isNull()).isTrue();
        JsonNode pending=awaiting.get("pending");
        assertThat(pending.get("status").asText()).isEqualTo("PENDING");
        long id=pending.get("id").asLong(), c=pending.get("communityId").asLong();
        User own=c==ca?a:b, other=c==ca?b:a;
        String decision=admin(c)+"/member-applications/"+id+"/decision";
        call(post(decision),other,Map.of("approved",true),403);
        call(post(admin(c==ca?cb:ca)+"/member-applications/"+id+"/decision"),other,Map.of("approved",true),404);
        call(delete("/api/me/member-applications/"+id),other,null,404);
        call(delete("/api/me/member-applications/"+id),member,null,204);
        String join="/api/communities/"+c+"/member-applications";
        long second=call(post(join),member,null,201).get("id").asLong();
        call(post(admin(c)+"/member-applications/"+second+"/decision"),own,Map.of("approved",false,"reason","请核实住址"),200);
        long third=call(post(join),member,null,201).get("id").asLong();
        String approve=admin(c)+"/member-applications/"+third+"/decision";
        call(post(approve),own,Map.of("approved",true),200);
        call(post(approve),own,Map.of("approved",true),409);
        JsonNode current=call(get(ME),member,null,200);
        assertThat(current.get("communityId").asLong()).isEqualTo(c);
        assertThat(current.get("membershipId").asLong()).isPositive();
        assertThat(current.get("balance").isIntegralNumber()).isTrue();
        assertThat(current.get("balance").asInt()).isZero();
        assertThat(current.get("pending").isNull()).isTrue();
        call(post(join),member,null,409);
        String role=admin(c)+"/administrators/"+member.id();
        call(put(role),other,null,403);
        call(put(role),own,null,204);
        call(get(admin(c)+"/member-applications"),member,null,200);
        call(delete(role),own,null,204);
        call(get(admin(c)+"/member-applications"),member,null,403);
    }

    @Test void delegatedAdminCanManageActiveLocalMembersAndOwnerIsProtected() throws Exception {
        User platform=user(true), owner=user(false), delegate=user(false), member=user(false);
        long community=open(owner,platform,details());
        String base=admin(community), roles=base+"/administrators/";
        String join="/api/communities/"+community+"/member-applications";
        long delegationRequest=call(post(join),delegate,null,201).get("id").asLong();
        call(post(base+"/member-applications/"+delegationRequest+"/decision"),owner,Map.of("approved",true),200);
        call(put(roles+delegate.id()),owner,null,204);
        long memberRequest=call(post(join),member,null,201).get("id").asLong();
        call(put(roles+member.id()),delegate,null,404);
        call(post(base+"/member-applications/"+memberRequest+"/decision"),delegate,Map.of("approved",true),200);
        call(put(roles+member.id()),delegate,null,204);
        call(get(base+"/members"),member,null,200);
        call(delete(roles+owner.id()),delegate,null,409);
        call(delete(roles+member.id()),delegate,null,204);
        call(get(base+"/members"),member,null,403);
        call(get(base+"/members"),owner,null,200);
    }
}
