package cn.community.carbon.activity;

import cn.community.carbon.auth.AccountService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class ActivityIT {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired AccountService accounts;
    record User(long id, String token) {}
    User user() throws Exception {
        String name = "ac"+UUID.randomUUID(), password = UUID.randomUUID().toString();
        long id = accounts.register(name,password).id();
        String token = call(post("/api/sessions"),null,Map.of("username",name,"password",password),200).get("token").asText();
        return new User(id,"Bearer "+token);
    }
    long community(User owner) {
        String name = "低碳社区"+UUID.randomUUID();
        db.update("INSERT INTO community_application(applicant_id,name,description,contact,status) VALUES(?,?,'测试','办公室','APPROVED')",owner.id,name);
        db.update("INSERT INTO community(application_id,owner_id,name,description,contact) SELECT id,applicant_id,name,description,contact FROM community_application WHERE name=?",name);
        long id = db.queryForObject("SELECT id FROM community WHERE name=?",Long.class,name);
        db.update("INSERT INTO community_admin VALUES(?,?)",id,owner.id);
        return id;
    }
    void join(User resident,long community) {
        db.update("INSERT INTO membership(account_id,community_id) VALUES(?,?)",resident.id,community);
        db.update("UPDATE resident_affiliation SET membership_id=(SELECT id FROM membership WHERE active_account=?) WHERE account_id=?",resident.id,resident.id);
        db.update("INSERT INTO membership_ledger(membership_id) SELECT id FROM membership WHERE active_account=?",resident.id);
    }
    JsonNode call(MockHttpServletRequestBuilder request, User user, Object body,int expected) throws Exception {
        if(user!=null) request.header("Authorization",user.token);
        if(body!=null) request.contentType("application/json").content(json.writeValueAsBytes(body));
        var response=mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as("%s %s",request,response.getContentAsString()).isEqualTo(expected);
        return json.readTree(response.getContentAsByteArray());
    }
    Map<String,Object> rule(String coefficient) {
        return Map.of("category","绿色出行","unit","公里","coefficient",coefficient,"basis","社区骑行换算公示",
            "basePoints",2,"pointsPerKg","10","dailyLimit",50,"monthlyLimit",200);
    }
    LocalDateTime now() { return LocalDateTime.now(ZoneId.of("Asia/Shanghai")).withNano(0); }
    Map<String,Object> event(long version, LocalDateTime deadline) {
        return Map.of("title","社区骑行","description","沿河骑行","startsAt",now().minusDays(2).toString(),
            "endsAt",now().plusDays(2).toString(),"signupDeadline",deadline.toString(),
            "proofRequirement","上传里程截图","ruleVersionId",version);
    }
    byte[] image() throws Exception {
        var bytes=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"png",bytes);
        return bytes.toByteArray();
    }
    MockHttpServletRequestBuilder claim(String activity, byte[] bytes) {
        return claim(activity,bytes,now().toLocalDate());
    }
    MockHttpServletRequestBuilder claim(String activity, byte[] bytes, LocalDate date) {
        return multipart(activity+"/claims").file(new MockMultipartFile("file","proof.png","image/png",bytes))
            .param("quantity","2.5").param("behaviorDate",date.toString());
    }

    @Test void endedActivityRejectsFirstClaimWithAnEarlierValidBehaviorDate() throws Exception {
        endedActivityRejectsClaim(false);
    }

    @Test void endedActivityRejectsRejectedClaimResubmission() throws Exception {
        endedActivityRejectsClaim(true);
    }

    void endedActivityRejectsClaim(boolean resubmission) throws Exception {
        User owner=user(), resident=user();
        long community=community(owner); join(resident,community);
        String admin="/api/admin/communities/"+community;
        long version=call(post(admin+"/rules"),owner,rule("0.56"),201).get("id").asLong();
        long id=call(post(admin+"/activities"),owner,event(version,now().plusDays(1)),201).get("id").asLong();
        String activity="/api/me/activities/"+id;
        call(post(activity+"/enrollments"),resident,null,201);
        LocalDate behaviorDate=now().minusDays(1).toLocalDate();
        if(resubmission) {
            long claim=call(claim(activity,image(),behaviorDate),resident,null,201).get("id").asLong();
            db.update("UPDATE carbon_claim SET status='REJECTED',reason='截图模糊' WHERE id=?",claim);
        }
        var ended=new HashMap<>(event(version,now().minusHours(2)));
        ended.put("endsAt",now().minusHours(1).toString());
        call(put(admin+"/activities/"+id),owner,ended,204);

        call(claim(activity,image(),behaviorDate),resident,null,409);
        assertThat(call(get("/api/me/claims"),resident,null,200)).hasSize(resubmission?1:0);
    }

    @Test void enrollmentAndCancellationRespectCommunityAndDeadline() throws Exception {
        User owner=user(), outsider=user(), resident=user(), late=user();
        long community=community(owner), foreign=community(outsider);
        join(outsider,foreign); join(resident,community); join(late,community);
        String admin="/api/admin/communities/"+community;
        var rule=call(post(admin+"/rules"),owner,rule("0.56"),201);
        long version=rule.get("id").asLong();
        long id=call(post(admin+"/activities"),owner,event(version,now().minusHours(1)),201).get("id").asLong();
        String activity="/api/me/activities/"+id, manage=admin+"/activities/"+id;
        call(post(activity+"/enrollments"),resident,null,409);
        call(put(manage),owner,event(version,now().plusHours(3)),204);
        call(post(activity+"/enrollments"),outsider,null,404);
        call(get(activity),outsider,null,404);
        call(post(activity+"/enrollments"),resident,null,201);
        call(post(activity+"/enrollments"),resident,null,409);
        assertThat(call(get(manage+"/enrollments"),owner,null,200)).hasSize(1);
        call(get(manage+"/enrollments"),outsider,null,403);
        call(post(manage+"/cancel"),owner,null,204);
        call(post(activity+"/enrollments"),late,null,409);
        call(claim(activity,image()),resident,null,409);
        assertThat(call(get("/api/me/notices"),resident,null,200).get(0).get("activityId").asLong()).isEqualTo(id);
        assertThat(call(get(manage+"/enrollments"),owner,null,200).get(0).get("status").asText()).isEqualTo("CANCELLED");
    }

    @Test void pendingClaimSurvivesCancellationAndProofIsPrivate() throws Exception {
        User owner=user(), resident=user(), stranger=user();
        long community=community(owner); community(stranger); join(resident,community);
        String admin="/api/admin/communities/"+community;
        long rule=call(post(admin+"/rules"),owner,rule("0.56"),201).get("id").asLong();
        long id=call(post(admin+"/activities"),owner,event(rule,now().plusDays(1)),201).get("id").asLong();
        String activity="/api/me/activities/"+id;
        call(post(activity+"/enrollments"),resident,null,201);
        call(claim(activity,new byte[]{1,2,3}),resident,null,400);
        call(claim(activity,new byte[5*1024*1024+1]),resident,null,413);
        long first=call(claim(activity,image()),resident,null,201).get("id").asLong();
        call(claim(activity,image()),resident,null,409);
        db.update("UPDATE carbon_claim SET status='REJECTED',reason='截图模糊' WHERE id=?",first);
        long latest=call(claim(activity,image()),resident,null,201).get("id").asLong();
        assertThat(latest).isNotEqualTo(first);
        long newVersion=call(put(admin+"/rules/"+rule),owner,rule("0.75"),201).get("id").asLong();
        assertThat(newVersion).isNotEqualTo(rule);
        call(post(admin+"/activities/"+id+"/cancel"),owner,null,204);
        var row=call(get(admin+"/claims"),owner,null,200).get(0);
        assertThat(row.get("id").asLong()).isEqualTo(latest);
        assertThat(row.get("status").asText()).isEqualTo("PENDING");
        assertThat(row.get("coefficient").decimalValue()).isEqualByComparingTo("0.56");
        assertThat(row.get("ruleVersionId").asLong()).isEqualTo(rule);
        String proof="/api/proofs/"+row.get("proofId").asLong();
        for(User allowed:List.of(owner,resident)) {
            var res=mvc.perform(get(proof).header("Authorization",allowed.token)).andReturn().getResponse();
            assertThat(res.getStatus()).isEqualTo(200);
            assertThat(res.getContentType()).isEqualTo("image/png");
            assertThat(ImageIO.read(new java.io.ByteArrayInputStream(res.getContentAsByteArray()))).isNotNull();
        }
        call(get(proof),stranger,null,404);
        call(get(proof),null,null,401);
        call(delete("/api/me/claims/"+latest),resident,null,204);
        assertThat(call(get("/api/me/claims"),resident,null,200).get(0).get("status").asText()).isEqualTo("WITHDRAWN");
    }
}
