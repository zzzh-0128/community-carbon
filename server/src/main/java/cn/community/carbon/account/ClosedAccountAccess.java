package cn.community.carbon.account;

import cn.dev33.satoken.stp.StpUtil;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;
import jakarta.servlet.http.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@Configuration
public class ClosedAccountAccess implements WebMvcConfigurer {
 private final JdbcTemplate db;
 public ClosedAccountAccess(JdbcTemplate db){this.db=db;}
 @Override public void addInterceptors(InterceptorRegistry registry){
  registry.addInterceptor(new HandlerInterceptor(){
   @Override public boolean preHandle(HttpServletRequest req,HttpServletResponse res,Object handler){
    // Check even public directory routes when a client supplies an old token.
    if(req.getHeader("Authorization")!=null || StpUtil.isLogin()) {
     StpUtil.checkLogin();long id=StpUtil.getLoginIdAsLong();
     if(db.queryForList("SELECT id FROM carbon_account WHERE id=? AND deleted_at IS NULL",Long.class,id).isEmpty())throw new ResponseStatusException(UNAUTHORIZED,"账号已注销");
    }
    return true;
   }
  }).addPathPatterns("/api/**");
 }
}
