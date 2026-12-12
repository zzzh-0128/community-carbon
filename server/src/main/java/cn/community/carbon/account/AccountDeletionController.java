package cn.community.carbon.account;
import cn.dev33.satoken.stp.StpUtil;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.NO_CONTENT;
@RestController
@RequestMapping("/api/me/deletion")
public class AccountDeletionController {
 record Reauth(@NotBlank @Size(max=72) String password){}
 record Confirmation(@NotBlank @Size(max=72) String password,@NotNull String confirmation,@NotNull Map<Long,Long> successors){}
 private final AccountDeletionService service;
 public AccountDeletionController(AccountDeletionService service){this.service=service;}
 @PostMapping("/preview") public Map<String,Object> preview(@Valid @RequestBody Reauth body){return service.preview(StpUtil.getLoginIdAsLong(),body.password());}
 @PostMapping @ResponseStatus(NO_CONTENT) public void delete(@Valid @RequestBody Confirmation body){service.delete(StpUtil.getLoginIdAsLong(),body.password(),body.confirmation(),body.successors());}
}
