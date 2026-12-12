package cn.community.carbon.account;

import cn.community.carbon.auth.AccountService;
import cn.community.carbon.audit.AuditService;
import cn.community.carbon.points.LedgerService;
import cn.dev33.satoken.stp.StpUtil;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class AccountDeletionService {
 private final JdbcTemplate db; private final AccountService accounts; private final LedgerService ledger;private final AuditService audit;
 public AccountDeletionService(JdbcTemplate db,AccountService accounts,LedgerService ledger,AuditService audit){this.db=db;this.accounts=accounts;this.ledger=ledger;this.audit=audit;}
 private long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
 private void verify(long actor,String password){
  if(!"RESIDENT".equals(db.queryForObject("SELECT role FROM carbon_account WHERE id=? FOR SHARE",String.class,actor)))throw new ResponseStatusException(FORBIDDEN,"平台账号不支持居民端注销");
  try {accounts.verifyPassword(actor,password);}
  catch(ResponseStatusException ex){
   // ActiveAccounts.lock already validated this session; a failed challenge is recoverable.
   if(ex.getStatusCode().value()==UNAUTHORIZED.value())throw new ResponseStatusException(BAD_REQUEST,ex.getReason());
   throw ex;
  }
 }
 private List<Map<String,Object>> candidates(long community,long actor){return db.queryForList("""
  SELECT u.id,u.display_name AS displayName,u.username FROM community_admin a JOIN carbon_account u ON u.id=a.account_id
  JOIN membership m ON m.active_account=u.id AND m.community_id=a.community_id
  WHERE a.community_id=? AND u.id<>? AND u.deleted_at IS NULL ORDER BY u.id
  """,community,actor);}
 @Transactional(isolation=Isolation.READ_COMMITTED)
 public Map<String,Object> preview(long actor,String password){
  ActiveAccounts.lock(db,actor);verify(actor,password);
  var owned=db.queryForList("SELECT id,name FROM community WHERE owner_id=? ORDER BY id",actor);
  for(var c:owned)c.put("successors",candidates(number(c,"id"),actor));
  return Map.of("accounts",db.queryForList("""
   SELECT m.id AS membershipId,c.name AS communityName,m.joined_at AS joinedAt,m.ended_at AS endedAt,l.balance
   FROM membership m JOIN membership_ledger l ON l.membership_id=m.id JOIN community c ON c.id=m.community_id WHERE m.account_id=? ORDER BY m.id
   """,actor),"pendingClaims",db.queryForObject("SELECT COUNT(*) FROM carbon_claim WHERE account_id=? AND status='PENDING'",Long.class,actor),
   "openOrders",db.queryForList("SELECT id,reward_name AS rewardName,points,status FROM reward_order WHERE account_id=? AND status IN ('PENDING','READY') ORDER BY id",actor),
   "pendingApplications",db.queryForObject("SELECT (SELECT COUNT(*) FROM member_application WHERE pending_account=?)+(SELECT COUNT(*) FROM community_application WHERE pending_applicant=?)",Long.class,actor,actor),
   "activeEnrollments",db.queryForObject("SELECT COUNT(*) FROM activity_enrollment WHERE account_id=? AND status='ACTIVE'",Long.class,actor),"ownedCommunities",owned);
 }
 @Transactional(isolation=Isolation.READ_COMMITTED)
 public void delete(long actor,String password,String confirmation,Map<Long,Long> successors){
  if(!"注销账号".equals(confirmation) || successors==null || successors.values().stream().anyMatch(Objects::isNull))throw new ResponseStatusException(BAD_REQUEST,"请明确确认注销账号");
  long[] locks=java.util.stream.LongStream.concat(java.util.stream.LongStream.of(actor),successors.values().stream().mapToLong(Long::longValue)).toArray();
  ActiveAccounts.lock(db,locks);verify(actor,password);
  var owned=db.queryForList("SELECT id FROM community WHERE owner_id=? ORDER BY id FOR UPDATE",actor);
  if(successors.size()!=owned.size())throw new ResponseStatusException(CONFLICT,"请为每个负责的社区选择接任管理员");
  for(var c:owned){long id=number(c,"id");Long next=successors.get(id);
   if(next==null || candidates(id,actor).stream().noneMatch(u->number(u,"id")==next))throw new ResponseStatusException(CONFLICT,"接任人资格已变化，请刷新后重新选择");
   db.update("UPDATE community SET owner_id=?,contact='' WHERE id=?",next,id);audit.record(actor,id,"OWNER_HANDOVER","ACCOUNT",next,"注销前移交负责人");
  }
  // Same resident -> order -> reward -> ledger ordering as redemption transitions.
  var orders=db.queryForList("SELECT * FROM reward_order WHERE account_id=? AND status IN ('PENDING','READY') ORDER BY id FOR UPDATE",actor);
  for(var o:orders){long id=number(o,"id"),community=number(o,"community_id"),reward=number(o,"reward_id");
   db.queryForObject("SELECT id FROM reward WHERE id=? FOR UPDATE",Long.class,reward);
   ledger.post(actor,number(o,"membership_id"),community,"REDEMPTION_REFUND",id,null,number(o,"points"),BigDecimal.ZERO,0,"注销取消未领取订单",actor);
   db.update("UPDATE reward SET stock=stock+1 WHERE id=?",reward);db.update("UPDATE reward_order SET status='CANCELLED' WHERE id=?",id);
   db.update("INSERT INTO reward_order_history(order_id,community_id,from_status,to_status,operator_id,reason) VALUES(?,?,?,'CANCELLED',?,'注销取消未领取订单')",id,community,o.get("status"),actor);
   audit.record(actor,community,"ORDER_CANCELLED","ORDER",id,"注销取消未领取订单");
  }
  var periods=db.queryForList("SELECT m.id,m.community_id,l.balance FROM membership m JOIN membership_ledger l ON l.membership_id=m.id WHERE m.account_id=? ORDER BY m.id FOR UPDATE",actor);
  for(var p:periods){long balance=number(p,"balance"),member=number(p,"id");if(balance>0)ledger.post(actor,member,number(p,"community_id"),"ACCOUNT_ABANDONMENT",member,null,-balance,BigDecimal.ZERO,0,"注销放弃剩余积分",actor);}
  db.update("UPDATE carbon_claim SET status='WITHDRAWN',decided_at=CURRENT_TIMESTAMP WHERE account_id=? AND status='PENDING'",actor);
  db.update("UPDATE member_application SET status='WITHDRAWN',decided_at=CURRENT_TIMESTAMP WHERE account_id=? AND status='PENDING'",actor);
  db.update("UPDATE community_application SET status='WITHDRAWN',decided_at=CURRENT_TIMESTAMP WHERE applicant_id=? AND status='PENDING'",actor);
  db.update("UPDATE activity_enrollment SET status='CANCELLED' WHERE account_id=? AND status='ACTIVE'",actor);
  db.update("DELETE p FROM claim_proof p JOIN carbon_claim c ON c.id=p.claim_id WHERE c.account_id=?",actor);
  db.update("DELETE FROM resident_notice WHERE account_id=?",actor);
  db.update("UPDATE community_application SET description='',contact='',name=CONCAT('已注销申请-',id),reason=NULL WHERE applicant_id=?",actor);
  db.update("DELETE FROM community_admin WHERE account_id=?",actor);
  db.update("UPDATE membership SET ended_at=CURRENT_TIMESTAMP WHERE account_id=? AND ended_at IS NULL",actor);
  db.update("UPDATE resident_affiliation SET membership_id=NULL WHERE account_id=?",actor);
  audit.record(actor,null,"ACCOUNT_DELETE","ACCOUNT",actor,"居民自主注销，保留去标识账务");
  db.update("UPDATE carbon_account SET deleted_at=CURRENT_TIMESTAMP,username=?,display_name='已注销居民',password_hash=? WHERE id=?",
    "deleted_"+UUID.randomUUID().toString().replace("-",""),UUID.randomUUID().toString(),actor);
  TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){StpUtil.logout(actor);}});
 }
}

