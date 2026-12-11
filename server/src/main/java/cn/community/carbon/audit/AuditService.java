package cn.community.carbon.audit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
@Service
public class AuditService {
 private final JdbcTemplate db;
 public AuditService(JdbcTemplate db) { this.db=db; }
 @Transactional(propagation=Propagation.MANDATORY)
 public void record(long actor,Long community,String action,String resource,long id,String reason) {
  db.update("INSERT INTO operation_log(actor_id,community_id,action,resource_type,resource_id,reason) VALUES(?,?,?,?,?,?)",
    actor,community,action,resource,id,reason==null?"":reason.substring(0,Math.min(500,reason.length())));
 }
}
