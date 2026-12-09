package cn.community.carbon.points;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class PointController {
    public record Decision(@NotNull Boolean approved,@Size(max=500) String reason) {}
    public record Adjustment(@Positive long communityId,@Positive long membershipId,@NotNull Long delta,
                             @NotBlank @Size(max=500) String reason,@NotBlank @Size(max=80) String requestId) {}
    private final PointAwardService awards;
    private final LedgerService ledger;
    public PointController(PointAwardService awards,LedgerService ledger) { this.awards=awards;this.ledger=ledger; }
    private long actor() { return StpUtil.getLoginIdAsLong(); }
    @ExceptionHandler(DuplicateKeyException.class)
    @ResponseStatus(org.springframework.http.HttpStatus.CONFLICT)
    public void duplicate() {}
    @PostMapping("/admin/claims/{id}/decision")
    public Map<String,Object> decide(@PathVariable long id,@Valid @RequestBody Decision request) {
        return awards.decide(actor(),id,request.approved(),request.reason());
    }
    @GetMapping("/me/ledger")
    public Map<String,Object> mine() { return ledger.mine(actor()); }
    @PostMapping("/admin/point-adjustments")
    public Map<String,Object> adjust(@Valid @RequestBody Adjustment request) {
        return ledger.adjust(actor(),request.communityId(),request.membershipId(),request.delta(),request.reason(),request.requestId());
    }
    @GetMapping("/admin/communities/{community}/point-accounts")
    public List<Map<String,Object>> accounts(@PathVariable long community) { return ledger.accounts(actor(),community); }
    @GetMapping("/admin/communities/{community}/ledger")
    public List<Map<String,Object>> entries(@PathVariable long community) { return ledger.managedEntries(actor(),community); }
}
