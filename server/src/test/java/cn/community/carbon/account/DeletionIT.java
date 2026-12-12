package cn.community.carbon.account;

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
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc(print=MockMvcPrint.NONE)
class DeletionIT {
 @Autowired MockMvc mvc; @Autowired JdbcTemplate db; @Autowired ObjectMapper json; @Autowired AccountService accounts;
 @Autowired javax.sql.DataSource dataSource;
 record User(long id,String name,String password,String token) {}
 User user() throws Exception {
  String name="del"+UUID.randomUUID(),password=UUID.randomUUID().toString(); long id=accounts.register(name,password).id();
  return new User(id,name,password,"Bearer "+call(post("/api/sessions"),null,Map.of("username",name,"password",password),200).path("token").asText());
 }
 JsonNode call(MockHttpServletRequestBuilder req,User user,Object body,int expected) throws Exception {
  if(user!=null) req.header("Authorization",user.token()); if(body!=null) req.contentType("application/json").content(json.writeValueAsBytes(body));
  var r=mvc.perform(req).andReturn().getResponse(); assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(expected);
  return r.getContentAsByteArray().length==0?json.nullNode():json.readTree(r.getContentAsByteArray());
 }
 long community(User owner) {
  String name="注销社区"+UUID.randomUUID(); db.update("INSERT INTO community_application(applicant_id,name,description,contact,status) VALUES(?,?,'测试','办公室','APPROVED')",owner.id(),name);
  db.update("INSERT INTO community(application_id,owner_id,name,description,contact) SELECT id,applicant_id,name,description,contact FROM community_application WHERE name=?",name);
  long id=db.queryForObject("SELECT id FROM community WHERE name=?",Long.class,name);db.update("INSERT INTO community_admin VALUES(?,?)",id,owner.id());return id;
 }
 long join(User u,long c,long balance) {
  db.update("INSERT INTO membership(account_id,community_id) VALUES(?,?)",u.id(),c);long m=db.queryForObject("SELECT id FROM membership WHERE active_account=?",Long.class,u.id());
  db.update("INSERT INTO membership_ledger VALUES(?,?)",m,balance);db.update("UPDATE resident_affiliation SET membership_id=? WHERE account_id=?",m,u.id());return m;
 }
 Map<String,Object> confirmation(User u) {return Map.of("password",u.password(),"confirmation","注销账号","successors",Map.of());}
 @Test void reauthExplicitConfirmationEveryPeriodAbandonmentAndOldTokensFail() throws Exception {
  var admin=user();long c=community(admin);var u=user();long old=join(u,c,17);db.update("UPDATE membership SET ended_at=CURRENT_TIMESTAMP WHERE id=?",old);long current=join(u,c,29);
  call(post("/api/me/deletion/preview"),u,Map.of("password","wrong"),400);
  call(get("/api/me"),u,null,200);
  call(post("/api/me/deletion"),u,Map.of("password","wrong","confirmation","注销账号","successors",Map.of()),400);
  call(get("/api/me"),u,null,200);
  call(post("/api/sessions"),null,Map.of("username",u.name(),"password","wrong"),401);
  var preview=call(post("/api/me/deletion/preview"),u,Map.of("password",u.password()),200); assertThat(preview.path("accounts")).hasSize(2);
  call(post("/api/me/deletion"),u,Map.of("password",u.password(),"confirmation","","successors",Map.of()),400);
  call(post("/api/me/deletion"),u,confirmation(u),204);
  assertThat(db.queryForObject("SELECT SUM(balance) FROM membership_ledger WHERE membership_id IN (?,?)",Long.class,old,current)).isZero();
  assertThat(db.queryForObject("SELECT SUM(delta) FROM points_ledger WHERE account_id=? AND source_type='ACCOUNT_ABANDONMENT'",Long.class,u.id())).isEqualTo(-46);
  assertThat(db.queryForObject("SELECT display_name FROM carbon_account WHERE id=?",String.class,u.id())).isEqualTo("已注销居民");
  assertThat(db.queryForObject("SELECT username FROM carbon_account WHERE id=?",String.class,u.id())).isNotEqualTo(u.name());
  for(String path:List.of("/api/me","/api/communities","/api/me/orders","/api/me/ledger","/api/proofs/1"))call(get(path),u,null,401);
  call(patch("/api/me"),u,Map.of("displayName","restored"),401);call(post("/api/me/deletion"),u,confirmation(u),401);
  call(post("/api/sessions"),null,Map.of("username",u.name(),"password",u.password()),401);
  assertThat(db.queryForObject("SELECT COUNT(*) FROM points_ledger WHERE account_id=?",Long.class,u.id())).isEqualTo(2);
 }
 long reward(long c) {db.update("INSERT INTO reward(community_id,name,description,points,stock,instructions,on_shelf) VALUES(?,'杯','奖品',20,10,'办公室',TRUE)",c);return db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);}
 long redeem(User u,long r,String request) throws Exception {return call(post("/api/orders"),u,Map.of("rewardId",r,"requestId",request),201).path("id").asLong();}
 @Test void completedOrdersStayCancelledRefundsStockAndLedgerExactlyOnce() throws Exception {
  var admin=user();long c=community(admin);var u=user();join(u,c,100);long r=reward(c);long completed=redeem(u,r,"done"),pending=redeem(u,r,"pending"),ready=redeem(u,r,"ready");
  String base="/api/admin/communities/"+c+"/orders/";
  for(long order:List.of(completed,ready))call(post(base+order+"/decision"),admin,Map.of("approved",true),200);
  call(post(base+completed+"/issue"),admin,null,200);
  call(post("/api/me/deletion"),u,confirmation(u),204);
  assertThat(db.queryForObject("SELECT status FROM reward_order WHERE id=?",String.class,completed)).isEqualTo("COMPLETED");
  assertThat(db.queryForObject("SELECT COUNT(*) FROM reward_order WHERE id IN (?,?) AND status='CANCELLED'",Long.class,pending,ready)).isEqualTo(2);
  assertThat(db.queryForObject("SELECT stock FROM reward WHERE id=?",Long.class,r)).isEqualTo(9);
  assertThat(db.queryForObject("SELECT COUNT(*) FROM points_ledger WHERE account_id=? AND source_type='REDEMPTION_REFUND'",Long.class,u.id())).isEqualTo(2);
  assertThat(db.queryForObject("SELECT SUM(delta) FROM points_ledger WHERE account_id=? AND source_type='ACCOUNT_ABANDONMENT'",Long.class,u.id())).isEqualTo(-80);
 }
 @Test void ownerMustNominateExistingActiveAdminAndPlatformIsExcluded() throws Exception {
  var owner=user();long c=community(owner);var successor=user();join(successor,c,0);
  var p=call(post("/api/me/deletion/preview"),owner,Map.of("password",owner.password()),200);assertThat(p.path("ownedCommunities").get(0).path("successors")).isEmpty();
  call(post("/api/me/deletion"),owner,confirmation(owner),409);
  db.update("INSERT INTO community_admin VALUES(?,?)",c,successor.id());
  p=call(post("/api/me/deletion/preview"),owner,Map.of("password",owner.password()),200);assertThat(p.path("ownedCommunities").get(0).path("successors")).hasSize(1);
  call(post("/api/me/deletion"),owner,Map.of("password",owner.password(),"confirmation","注销账号","successors",Map.of(""+c,successor.id())),204);
  assertThat(db.queryForObject("SELECT owner_id FROM community WHERE id=?",Long.class,c)).isEqualTo(successor.id());
  assertThat(db.queryForObject("SELECT contact FROM community WHERE id=?",String.class,c)).isEmpty();
  assertThat(db.queryForObject("SELECT COUNT(*) FROM community_admin WHERE account_id=?",Long.class,owner.id())).isZero();
  var platform=user();db.update("UPDATE carbon_account SET role='PLATFORM_ADMIN' WHERE id=?",platform.id());call(post("/api/me/deletion"),platform,confirmation(platform),403);
 }
 @Test void realTransactionFailureRollsBackAndRetrySucceeds() throws Exception {
  var admin=user();long c=community(admin);var u=user();long m=join(u,c,100);long r=reward(c);long order=redeem(u,r,"retry");
  // A real InnoDB FK blocks the final account update after refund/abandonment;
  // rollback must undo every earlier business write, just like a BLOB deletion failure.
  db.execute("CREATE TABLE deletion_guard_"+u.id()+" (marker VARCHAR(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_as_ci PRIMARY KEY, FOREIGN KEY(marker) REFERENCES carbon_account(username) ON UPDATE RESTRICT) ENGINE=InnoDB");
  try {
   db.update("INSERT INTO deletion_guard_"+u.id()+" VALUES(?)",u.name());
   assertThatThrownBy(()->call(post("/api/me/deletion"),u,confirmation(u),204)).isInstanceOf(Exception.class);
   assertThat(db.queryForObject("SELECT balance FROM membership_ledger WHERE membership_id=?",Long.class,m)).isEqualTo(80);
   assertThat(db.queryForObject("SELECT status FROM reward_order WHERE id=?",String.class,order)).isEqualTo("PENDING");
   assertThat(db.queryForObject("SELECT stock FROM reward WHERE id=?",Long.class,r)).isEqualTo(9);
   call(get("/api/me"),u,null,200);
  } finally {db.execute("DROP TABLE deletion_guard_"+u.id());}
  call(post("/api/me/deletion"),u,confirmation(u),204);
  assertThat(db.queryForObject("SELECT stock FROM reward WHERE id=?",Long.class,r)).isEqualTo(10);
 }

 long proof(User u,long c,long m) {
  db.update("INSERT INTO activity_rule_version(community_id,version_no,category,unit,coefficient,basis,base_points,points_per_kg,daily_limit,monthly_limit) VALUES(?,1,'骑行','km',1,'依据',1,1,100,1000)",c);long v=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
  db.update("INSERT INTO activity(community_id,rule_version_id,title,description,starts_at,ends_at,signup_deadline,proof_requirement) VALUES(?,?,'活动','说明',NOW()-INTERVAL 1 DAY,NOW()+INTERVAL 1 DAY,NOW(),'截图')",c,v);long a=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
  db.update("INSERT INTO activity_enrollment(activity_id,community_id,membership_id,account_id) VALUES(?,?,?,?)",a,c,m,u.id());long e=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
  db.update("INSERT INTO carbon_claim(enrollment_id,account_id,community_id,membership_id,rule_version_id,category,unit,quantity,behavior_date,coefficient,basis,base_points,points_per_kg,daily_limit,monthly_limit) VALUES(?,?,?,?,?,'骑行','km',1,CURRENT_DATE,1,'依据',1,1,100,1000)",e,u.id(),c,m,v);long claim=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
  db.update("INSERT INTO claim_proof(claim_id,community_id,media_type,content) VALUES(?,?,'image/png',?)",claim,c,new byte[]{1,2,3});return db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
 }
 @Test void privateBlobsAndOpenApplicationsAreRemovedAtomically() throws Exception {
  var admin=user();long c=community(admin);var u=user();long m=join(u,c,0);long proof=proof(u,c,m);
  db.update("INSERT INTO member_application(account_id,community_id,application_type,source_membership_id) VALUES(?,?,'TRANSFER',?)",u.id(),c,m);
  db.update("INSERT INTO community_application(applicant_id,name,description,contact) VALUES(?,'私人申请','私人说明','私人联系方式')",u.id());
  var p=call(post("/api/me/deletion/preview"),u,Map.of("password",u.password()),200);assertThat(p.path("pendingClaims").asInt()).isEqualTo(1);assertThat(p.path("pendingApplications").asInt()).isEqualTo(2);
  call(post("/api/me/deletion"),u,confirmation(u),204);
  assertThat(db.queryForObject("SELECT COUNT(*) FROM claim_proof WHERE id=?",Long.class,proof)).isZero();
  assertThat(db.queryForObject("SELECT status FROM carbon_claim WHERE account_id=?",String.class,u.id())).isEqualTo("WITHDRAWN");
  assertThat(db.queryForObject("SELECT status FROM member_application WHERE account_id=?",String.class,u.id())).isEqualTo("WITHDRAWN");
  assertThat(db.queryForObject("SELECT status FROM community_application WHERE applicant_id=?",String.class,u.id())).isEqualTo("WITHDRAWN");
  call(get("/api/proofs/"+proof),admin,null,404);call(get("/api/proofs/"+proof),u,null,401);
 }
 @Test void deletionAndIssueSerializeWithoutDoubleRefundOrRevival() throws Exception {
  var admin=user();long c=community(admin);var u=user();long m=join(u,c,100);long r=reward(c),order=redeem(u,r,"race");
  call(post("/api/admin/communities/"+c+"/orders/"+order+"/decision"),admin,Map.of("approved",true),200);
  try(var lock=dataSource.getConnection();var pool=Executors.newFixedThreadPool(2)) {
   lock.setAutoCommit(false);try(var st=lock.prepareStatement("SELECT account_id FROM resident_affiliation WHERE account_id=? FOR UPDATE")){st.setLong(1,u.id());st.executeQuery().close();}
   var a=pool.submit(()->call(post("/api/me/deletion"),u,confirmation(u),204));
   var b=pool.submit(()->mvc.perform(post("/api/admin/communities/"+c+"/orders/"+order+"/issue").header("Authorization",admin.token())).andReturn().getResponse().getStatus());
   try {long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);long waiting=0;while(System.nanoTime()<end){waiting=db.queryForList("SHOW FULL PROCESSLIST").stream().map(row->Objects.toString(row.get("Info"),"")).filter(sql->sql.contains("resident_affiliation")&&sql.contains("FOR UPDATE")).count();if(waiting>=2)break;Thread.sleep(20);}assertThat(waiting).isGreaterThanOrEqualTo(2);}finally{lock.rollback();}
   a.get(20,TimeUnit.SECONDS);assertThat(b.get(20,TimeUnit.SECONDS)).isIn(200,409,401);
  }
  String state=db.queryForObject("SELECT status FROM reward_order WHERE id=?",String.class,order);
  assertThat(state).isIn("COMPLETED","CANCELLED");assertThat(db.queryForObject("SELECT stock FROM reward WHERE id=?",Long.class,r)).isEqualTo(state.equals("COMPLETED")?9:10);
  assertThat(db.queryForObject("SELECT balance FROM membership_ledger WHERE membership_id=?",Long.class,m)).isZero();
 }

 @Test void loginAndProfileAlreadyInFlightCannotRestoreClosedIdentity() throws Exception {
  var u=user();
  try(var lock=dataSource.getConnection();var pool=Executors.newFixedThreadPool(3)) {
   lock.setAutoCommit(false);try(var st=lock.prepareStatement("SELECT account_id FROM resident_affiliation WHERE account_id=? FOR UPDATE")){st.setLong(1,u.id());st.executeQuery().close();}
   var a=pool.submit(()->call(post("/api/me/deletion"),u,confirmation(u),204));
   var b=pool.submit(()->mvc.perform(patch("/api/me").header("Authorization",u.token()).contentType("application/json").content(json.writeValueAsBytes(Map.of("displayName","cannot revive")))).andReturn().getResponse().getStatus());
   var login=pool.submit(()->mvc.perform(post("/api/sessions").contentType("application/json").content(json.writeValueAsBytes(Map.of("username",u.name(),"password",u.password())))).andReturn().getResponse());
   try {long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);long waiting=0;while(System.nanoTime()<end){waiting=db.queryForList("SHOW FULL PROCESSLIST").stream().map(row->Objects.toString(row.get("Info"),"")).filter(sql->sql.contains("resident_affiliation")&&sql.contains("FOR UPDATE")).count();if(waiting>=3)break;Thread.sleep(20);}assertThat(waiting).isGreaterThanOrEqualTo(3);}finally{lock.rollback();}
   a.get(25,TimeUnit.SECONDS);assertThat(b.get(25,TimeUnit.SECONDS)).isIn(200,401);
   var response=login.get(25,TimeUnit.SECONDS);assertThat(response.getStatus()).isIn(200,401);
   if(response.getStatus()==200){String token=json.readTree(response.getContentAsByteArray()).path("token").asText();call(get("/api/me"),new User(u.id(),u.name(),u.password(),"Bearer "+token),null,401);}
  }
  assertThat(db.queryForObject("SELECT display_name FROM carbon_account WHERE id=?",String.class,u.id())).isEqualTo("已注销居民");
  assertThat(db.queryForObject("SELECT deleted_at IS NOT NULL FROM carbon_account WHERE id=?",Boolean.class,u.id())).isTrue();
 }
}
