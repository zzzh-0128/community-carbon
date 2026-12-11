package cn.community.carbon.community;

import cn.community.carbon.membership.MembershipService;
import cn.dev33.satoken.stp.StpUtil;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
public class CommunityController {
    record Application(@NotBlank @Size(max=100) String name, @NotBlank @Size(max=1000) String description,
                       @NotBlank @Size(max=160) String contact) {}
    record Decision(@NotNull Boolean approved, @Size(max=500) String reason) {
        String explanation() {
            if (approved) return null;
            if (reason == null || reason.isBlank()) throw new ResponseStatusException(BAD_REQUEST, "Reason required");
            return reason.strip();
        }
    }
    private final CommunityApplicationService communities;
    private final MembershipService members;
    private final cn.community.carbon.membership.TransferService transfers;
    public CommunityController(CommunityApplicationService communities, MembershipService members, cn.community.carbon.membership.TransferService transfers) {
        this.communities = communities;
        this.members = members;
        this.transfers = transfers;
    }
    private long actor() { return StpUtil.getLoginIdAsLong(); }

    @ExceptionHandler(DuplicateKeyException.class)
    @ResponseStatus(CONFLICT)
    void duplicate() {}

    @GetMapping("/communities")
    public List<Map<String,Object>> directory() { actor(); return communities.communities(); }
    @GetMapping("/me/admin-communities")
    public List<Map<String,Object>> managed() { return communities.managed(actor()); }
    @PostMapping("/community-applications")
    @ResponseStatus(CREATED)
    public Map<String,Long> submit(@Valid @RequestBody Application request) {
        return Map.of("id", communities.apply(actor(), request.name(), request.description(), request.contact()));
    }
    @GetMapping("/community-applications")
    public List<Map<String,Object>> applications() { return communities.mine(actor()); }
    @GetMapping("/platform/community-applications")
    public List<Map<String,Object>> platformApplications() { return communities.applications(actor()); }
    @PostMapping("/platform/community-applications/{id}/decision")
    public Map<String,Long> decideCommunity(@PathVariable long id, @Valid @RequestBody Decision request) {
        return communities.decide(actor(), id, request.approved(), request.explanation());
    }
    @GetMapping("/me/membership")
    public Map<String,Object> membership() { return members.current(actor()); }
    @PostMapping("/communities/{community}/member-applications")
    @ResponseStatus(CREATED)
    public Map<String,Long> join(@PathVariable long community) { return Map.of("id",members.apply(actor(), community)); }
    @GetMapping("/communities/{community}/transfer-applications/preview")
    public Map<String,Object> transferPreview(@PathVariable long community) { return transfers.preview(actor(),community); }
    @PostMapping("/communities/{community}/transfer-applications")
    @ResponseStatus(CREATED)
    public Map<String,Long> transfer(@PathVariable long community) { return Map.of("id",transfers.apply(actor(),community)); }
    @DeleteMapping("/me/member-applications/{id}")
    @ResponseStatus(NO_CONTENT)
    public void withdraw(@PathVariable long id) { members.withdraw(actor(), id); }
    @GetMapping("/admin/communities/{community}/member-applications")
    public List<Map<String,Object>> joinApplications(@PathVariable long community) { return members.applications(actor(), community); }
    @PostMapping("/admin/communities/{community}/member-applications/{id}/decision")
    public Map<String,Long> decideMember(@PathVariable long community,@PathVariable long id,@Valid @RequestBody Decision request) {
        members.decide(actor(),community,id,request.approved(),request.explanation());
        return Map.of("id",id);
    }
    @GetMapping("/admin/communities/{community}/members")
    public List<Map<String,Object>> roster(@PathVariable long community) { return members.members(actor(), community); }
    @PutMapping("/admin/communities/{community}/administrators/{id}")
    @ResponseStatus(NO_CONTENT)
    public void promote(@PathVariable long community,@PathVariable long id) { members.setAdmin(actor(),community,id,true); }
    @DeleteMapping("/admin/communities/{community}/administrators/{id}")
    @ResponseStatus(NO_CONTENT)
    public void demote(@PathVariable long community,@PathVariable long id) { members.setAdmin(actor(),community,id,false); }
}

