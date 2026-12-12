package cn.community.carbon.account;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** Affiliation rows survive closure and are always acquired before business rows. */
public final class ActiveAccounts {
 private ActiveAccounts() {}
 public static void require(JdbcTemplate db,long id) {
  if(db.queryForList("SELECT id FROM carbon_account WHERE id=? AND deleted_at IS NULL FOR SHARE",Long.class,id).isEmpty())
   throw new ResponseStatusException(UNAUTHORIZED,"账号已注销");
 }
 public static void lock(JdbcTemplate db,long... ids) {
  Arrays.stream(ids).distinct().sorted().forEach(id->{
   if(db.queryForList("SELECT account_id FROM resident_affiliation WHERE account_id=? FOR UPDATE",Long.class,id).isEmpty())throw new ResponseStatusException(NOT_FOUND);
   require(db,id);
  });
 }
}
