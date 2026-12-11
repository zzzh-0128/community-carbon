package cn.community.carbon.notice;
import cn.community.carbon.audit.AuditService;
import cn.community.carbon.community.CommunityApplicationService;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
@Service
public class NoticeService {
 public record Announcement(@NotBlank @Size(max=120) String title,@NotBlank @Size(max=10000) String content) {}
 private final JdbcTemplate db; private final CommunityApplicationService communities; private final AuditService audit;
 public NoticeService(JdbcTemplate db,CommunityApplicationService communities,AuditService audit) {this.db=db;this.communities=communities;this.audit=audit;}
 private static final String COLUMNS="SELECT id,community_id AS communityId,title,content,status,published_at AS publishedAt,updated_at AS updatedAt FROM community_announcement";
 public List<Map<String,Object>> managed(long actor,long community) {communities.requireAdmin(actor,community);return db.queryForList(COLUMNS+" WHERE community_id=? ORDER BY id DESC",community);}
 public List<Map<String,Object>> mine(long actor) {
  return db.queryForList(COLUMNS+" WHERE status='PUBLISHED' AND community_id IN (SELECT community_id FROM membership WHERE active_account=?) ORDER BY published_at DESC,id DESC",actor);
 }
 private void require(long id,long community) {if(db.queryForList("SELECT id FROM community_announcement WHERE id=? AND community_id=? FOR UPDATE",id,community).isEmpty())throw new ResponseStatusException(NOT_FOUND);}
 @Transactional public long save(long actor,long community,Long id,Announcement value) {
  communities.requireAdmin(actor,community);
  if(id==null) {db.update("INSERT INTO community_announcement(community_id,title,content) VALUES(?,?,?)",community,value.title().strip(),value.content().strip());id=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);}
  else {require(id,community);db.update("UPDATE community_announcement SET title=?,content=?,status='DRAFT',published_at=NULL WHERE id=?",value.title().strip(),value.content().strip(),id);}
  audit.record(actor,community,"ANNOUNCEMENT_SAVE","ANNOUNCEMENT",id,"保存草稿");return id;
 }
 @Transactional public void publish(long actor,long community,long id) {
  communities.requireAdmin(actor,community);require(id,community);
  if(db.update("UPDATE community_announcement SET status='PUBLISHED',published_at=CURRENT_TIMESTAMP WHERE id=? AND status='DRAFT'",id)>0)
   audit.record(actor,community,"ANNOUNCEMENT_PUBLISH","ANNOUNCEMENT",id,"发布公告");
 }
 @Transactional public void delete(long actor,long community,long id) {communities.requireAdmin(actor,community);require(id,community);db.update("DELETE FROM community_announcement WHERE id=?",id);audit.record(actor,community,"ANNOUNCEMENT_DELETE","ANNOUNCEMENT",id,"删除公告");}
}
