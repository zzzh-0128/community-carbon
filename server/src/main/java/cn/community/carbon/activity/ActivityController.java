package cn.community.carbon.activity;

import cn.community.carbon.claim.ClaimService;
import cn.community.carbon.proof.ClaimImage;
import cn.dev33.satoken.stp.StpUtil;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
public class ActivityController {
    private final ActivityService activities;
    private final ClaimService claims;
    public ActivityController(ActivityService activities,ClaimService claims) {
        this.activities=activities;
        this.claims=claims;
    }
    private long actor() { return StpUtil.getLoginIdAsLong(); }
    @ExceptionHandler(DuplicateKeyException.class)
    @ResponseStatus(CONFLICT)
    void duplicate() {}

    @GetMapping("/admin/communities/{community}/rules")
    public List<Map<String,Object>> rules(@PathVariable long community) { return activities.rules(actor(),community); }
    @PostMapping("/admin/communities/{community}/rules")
    @ResponseStatus(CREATED)
    public Map<String,Long> rule(@PathVariable long community,@Valid @RequestBody ActivityService.Rule rule) {
        return Map.of("id",activities.saveRule(actor(),community,null,rule));
    }
    @PutMapping("/admin/communities/{community}/rules/{id}")
    @ResponseStatus(CREATED)
    public Map<String,Long> revise(@PathVariable long community,@PathVariable long id,@Valid @RequestBody ActivityService.Rule rule) {
        return Map.of("id",activities.saveRule(actor(),community,id,rule));
    }
    @GetMapping("/admin/communities/{community}/activities")
    public List<Map<String,Object>> events(@PathVariable long community) { return activities.managedEvents(actor(),community); }
    @PostMapping("/admin/communities/{community}/activities")
    @ResponseStatus(CREATED)
    public Map<String,Long> publish(@PathVariable long community,@Valid @RequestBody ActivityService.Event event) {
        return Map.of("id",activities.saveEvent(actor(),community,null,event));
    }
    @PutMapping("/admin/communities/{community}/activities/{id}")
    @ResponseStatus(NO_CONTENT)
    public void edit(@PathVariable long community,@PathVariable long id,@Valid @RequestBody ActivityService.Event event) {
        activities.saveEvent(actor(),community,id,event);
    }
    @PostMapping("/admin/communities/{community}/activities/{id}/cancel")
    @ResponseStatus(NO_CONTENT)
    public void cancel(@PathVariable long community,@PathVariable long id) { activities.cancel(actor(),community,id); }
    @GetMapping("/admin/communities/{community}/activities/{id}/enrollments")
    public List<Map<String,Object>> roster(@PathVariable long community,@PathVariable long id) { return activities.roster(actor(),community,id); }
    @GetMapping("/me/activities")
    public List<Map<String,Object>> available() { return activities.residentEvents(actor(),null); }
    @GetMapping("/me/activities/{id}")
    public Map<String,Object> event(@PathVariable long id) { return activities.residentEvents(actor(),id).getFirst(); }
    @PostMapping("/me/activities/{id}/enrollments")
    @ResponseStatus(CREATED)
    public Map<String,Long> enroll(@PathVariable long id) { return Map.of("id",activities.enroll(actor(),id)); }
    @GetMapping("/me/notices")
    public List<Map<String,Object>> notices() { return activities.notices(actor()); }
    @PostMapping(value="/me/activities/{id}/claims",consumes="multipart/form-data")
    @ResponseStatus(CREATED)
    public Map<String,Long> claim(@PathVariable long id,@RequestParam BigDecimal quantity,@RequestParam LocalDate behaviorDate,
                                 @RequestParam MultipartFile file) {
        return Map.of("id",claims.submit(actor(),id,quantity,behaviorDate,ClaimImage.read(file)));
    }
    @GetMapping("/me/claims")
    public List<Map<String,Object>> mine() { return claims.mine(actor()); }
    @DeleteMapping("/me/claims/{id}")
    @ResponseStatus(NO_CONTENT)
    public void withdraw(@PathVariable long id) { claims.withdraw(actor(),id); }
    @GetMapping("/admin/communities/{community}/claims")
    public List<Map<String,Object>> review(@PathVariable long community) { return claims.review(actor(),community); }
}
