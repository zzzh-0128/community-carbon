package cn.community.carbon.report;

import cn.community.carbon.community.CommunityApplicationService;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class ReportService {
 private final JdbcTemplate db; private final CommunityApplicationService communities;
 public ReportService(JdbcTemplate db,CommunityApplicationService communities) {this.db=db;this.communities=communities;}
 // TIMESTAMP columns are returned in the connection timezone. Use its epoch to derive a fixed Beijing calendar date without named timezone tables.
 private String day(String column) {return "DATE(TIMESTAMPADD(SECOND,UNIX_TIMESTAMP("+column+")+28800,CAST('1970-01-01 00:00:00' AS DATETIME)))";}
 public record Range(LocalDate from,LocalDate to) {}
 public Range range(LocalDate from,LocalDate to) {
  if(to==null)to=LocalDate.now(cn.community.carbon.activity.ActivityService.BEIJING);
  if(from==null)from=to.minusDays(29);
  if(to.isBefore(from)||java.time.temporal.ChronoUnit.DAYS.between(from,to)>365)throw new ResponseStatusException(BAD_REQUEST,"请选择不超过366天的有效日期区间");
  return new Range(from,to);
 }
 private String scope(long actor,Long community,Long membership,String alias) {
  if(community!=null) {communities.requireAdmin(actor,community);return alias+".community_id="+community;}
  if(membership!=null && db.queryForList("SELECT id FROM membership WHERE id=? AND account_id=?",membership,actor).isEmpty())throw new ResponseStatusException(NOT_FOUND);
  return alias+".account_id="+actor+(membership==null?"":" AND "+alias+".membership_id="+membership);
 }
 @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
 public Map<String,Object> report(long actor,Long community,Long membership,LocalDate from,LocalDate to) {
  String filter=scope(actor,community,membership,"l");Range r=range(from,to);
  var result=new LinkedHashMap<String,Object>();result.put("from",r.from());result.put("to",r.to());
  result.put("scope",community!=null?"COMMUNITY":membership!=null?"MEMBERSHIP":"PERSONAL_ALL_MEMBERSHIPS");
  result.putAll(db.queryForMap("SELECT COALESCE(SUM(l.delta),0) AS awardedPoints,COALESCE(SUM(l.carbon_kg),0) AS carbonKg,COUNT(DISTINCT l.account_id) AS participantCount,COUNT(DISTINCT e.activity_id) AS participatedActivities FROM points_ledger l JOIN carbon_claim c ON c.id=l.source_id JOIN activity_enrollment e ON e.id=c.enrollment_id WHERE l.source_type='CLAIM' AND "+filter+" AND c.behavior_date BETWEEN ? AND ?",r.from(),r.to()));
  String orderScope=scope(actor,community,membership,"o");
  result.putAll(db.queryForMap("SELECT COUNT(*) AS orderCount,COALESCE(SUM(status='COMPLETED'),0) AS completedOrders,COALESCE(SUM(status='CANCELLED'),0) AS cancelledOrders,COALESCE(SUM(status='REJECTED'),0) AS rejectedOrders,COALESCE(SUM(IF(status='COMPLETED',points,0)),0) AS completedOrderPoints FROM reward_order o WHERE "+orderScope+" AND "+day("o.created_at")+" BETWEEN ? AND ?",r.from(),r.to()));
  if(community!=null) {
   result.put("memberCount",db.queryForObject("SELECT COUNT(*) FROM membership WHERE community_id=? AND ended_at IS NULL",Long.class,community));
   result.put("activityCount",db.queryForObject("SELECT COUNT(*) FROM activity WHERE community_id=? AND DATE(starts_at) BETWEEN ? AND ?",Long.class,community,r.from(),r.to()));
  } else {result.put("activityCount",result.get("participatedActivities"));}
  result.put("memberCountAt",LocalDateTime.now(cn.community.carbon.activity.ActivityService.BEIJING));
  var daily=db.queryForList("SELECT c.behavior_date AS date,SUM(l.delta) AS awardedPoints,SUM(l.carbon_kg) AS carbonKg,COUNT(DISTINCT l.account_id) AS participants FROM points_ledger l JOIN carbon_claim c ON c.id=l.source_id WHERE l.source_type='CLAIM' AND "+filter+" AND c.behavior_date BETWEEN ? AND ? GROUP BY c.behavior_date ORDER BY c.behavior_date",r.from(),r.to());
  List<Map<String,Object>> trend=new ArrayList<>();
  for(LocalDate d=r.from();!d.isAfter(r.to());d=d.plusDays(1)) {
   final String date=d.toString();var row=daily.stream().filter(x->x.get("date").toString().equals(date)).findFirst();
   trend.add(row.orElseGet(()->Map.of("date",date,"awardedPoints",0,"carbonKg",0,"participants",0)));
  }
  result.put("trend",trend);return result;
 }
 public List<Map<String,Object>> logs(long actor,long community) {
  communities.requireAdmin(actor,community);
  return db.queryForList("SELECT l.id,l.community_id AS communityId,l.actor_id AS actorId,u.display_name AS actorName,l.action,l.resource_type AS resourceType,l.resource_id AS resourceId,l.reason,l.created_at AS createdAt FROM operation_log l JOIN carbon_account u ON u.id=l.actor_id WHERE l.community_id=? ORDER BY l.id DESC",community);
 }
 @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
 public byte[] export(long actor,long community,String kind,LocalDate from,LocalDate to) {
  communities.requireAdmin(actor,community);Range r=range(from,to);
  List<Map<String,Object>> rows;
  List<String> columns;
  if(kind.equals("orders")) {
   columns=List.of("id","accountId","membershipId","rewardName","points","instructions","status","createdAt");
   rows=db.queryForList("SELECT o.id,o.account_id AS accountId,o.membership_id AS membershipId,o.reward_name AS rewardName,o.points,o.instructions,o.status,o.created_at AS createdAt FROM reward_order o WHERE o.community_id=? AND "+day("o.created_at")+" BETWEEN ? AND ? ORDER BY o.id",community,r.from(),r.to());
  } else if(kind.equals("ledger")) {
   columns=List.of("id","accountId","membershipId","sourceType","sourceId","delta","balanceAfter","carbonKg","reason","behaviorDate","createdAt");
   rows=db.queryForList("SELECT l.id,l.account_id AS accountId,l.membership_id AS membershipId,l.source_type AS sourceType,l.source_id AS sourceId,l.delta,l.balance_after AS balanceAfter,l.carbon_kg AS carbonKg,l.reason,c.behavior_date AS behaviorDate,l.created_at AS createdAt FROM points_ledger l LEFT JOIN carbon_claim c ON l.source_type='CLAIM' AND c.id=l.source_id WHERE l.community_id=? AND COALESCE(c.behavior_date,"+day("l.created_at")+") BETWEEN ? AND ? ORDER BY l.id",community,r.from(),r.to());
  } else throw new ResponseStatusException(NOT_FOUND);
  StringBuilder csv=new StringBuilder("\uFEFF").append(String.join(",",columns)).append("\r\n");
  for(var row:rows)csv.append(columns.stream().map(c->cell(row.get(c))).collect(Collectors.joining(","))).append("\r\n");
  return csv.toString().getBytes(StandardCharsets.UTF_8);
 }
 private String cell(Object value) {
  if(value==null)return "";
  if(value instanceof Number)return value.toString();
  String s=value.toString();String leading=s.stripLeading();
  if(!leading.isEmpty() && "=+-@".indexOf(leading.charAt(0))>=0 || s.startsWith("\t") || s.startsWith("\r") || s.startsWith("\n"))s="'"+s;
  return "\""+s.replace("\"","\"\"")+"\"";
 }
}

