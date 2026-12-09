package cn.community.carbon.reward;

import cn.community.carbon.proof.ClaimImage;
import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
public class RewardController {
    private final RedemptionService service;
    public RewardController(RedemptionService service) { this.service=service; }
    private long actor() { return StpUtil.getLoginIdAsLong(); }
    private void fields(JsonNode body,String... allowed) {
        if(body==null || !body.isObject()) throw new ResponseStatusException(BAD_REQUEST);
        var keys=Set.of(allowed);
        body.fieldNames().forEachRemaining(key->{ if(!keys.contains(key)) throw new ResponseStatusException(BAD_REQUEST,"不支持的字段"); });
    }
    private long integer(JsonNode body,String field) {
        var value=body.path(field);
        if(!value.isIntegralNumber() || !value.canConvertToLong()) throw new ResponseStatusException(BAD_REQUEST,"请填写整数");
        return value.longValue();
    }
    private String string(JsonNode body,String field) {
        var value=body.path(field);
        if(!value.isTextual()) throw new ResponseStatusException(BAD_REQUEST);
        return value.textValue();
    }
    private boolean bool(JsonNode body,String field) {
        if(!body.path(field).isBoolean()) throw new ResponseStatusException(BAD_REQUEST);
        return body.path(field).booleanValue();
    }
    private RedemptionService.Reward reward(JsonNode body) {
        fields(body,"name","description","points","stock","onShelf","instructions","expectedStock");
        return new RedemptionService.Reward(string(body,"name"),string(body,"description"),integer(body,"points"),integer(body,"stock"),bool(body,"onShelf"),string(body,"instructions"),body.has("expectedStock")?integer(body,"expectedStock"):null);
    }
    @ExceptionHandler(DuplicateKeyException.class) @ResponseStatus(CONFLICT)
    void duplicate() {}
    @GetMapping("/admin/communities/{community}/rewards")
    public List<Map<String,Object>> rewards(@PathVariable long community) { return service.managedRewards(actor(),community); }
    @PostMapping("/admin/communities/{community}/rewards") @ResponseStatus(CREATED)
    public Map<String,Long> create(@PathVariable long community,@RequestBody JsonNode body) { return service.saveReward(actor(),community,null,reward(body)); }
    @PutMapping("/admin/communities/{community}/rewards/{id}")
    public Map<String,Long> edit(@PathVariable long community,@PathVariable long id,@RequestBody JsonNode body) { return service.saveReward(actor(),community,id,reward(body)); }
    @PostMapping("/admin/communities/{community}/rewards/{id}/shelf") @ResponseStatus(NO_CONTENT)
    public void shelf(@PathVariable long community,@PathVariable long id,@RequestBody JsonNode body) {
        fields(body,"onShelf");service.shelf(actor(),community,id,bool(body,"onShelf"));
    }
    @PostMapping(value="/admin/communities/{community}/rewards/{id}/image",consumes="multipart/form-data") @ResponseStatus(NO_CONTENT)
    public void upload(@PathVariable long community,@PathVariable long id,@RequestParam MultipartFile file) { service.saveImage(actor(),community,id,ClaimImage.read(file)); }
    @GetMapping("/rewards/{id}/image")
    public ResponseEntity<byte[]> image(@PathVariable long id) {
        var image=service.image(actor(),id);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.mediaType())).cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff").body(image.content());
    }
    @GetMapping("/me/rewards")
    public List<Map<String,Object>> catalog() { return service.catalog(actor(),null); }
    @GetMapping("/me/rewards/{id}")
    public Map<String,Object> reward(@PathVariable long id) { return service.catalog(actor(),id).getFirst(); }
    @PostMapping("/orders") @ResponseStatus(CREATED)
    public Map<String,Object> redeem(@RequestBody JsonNode body) {
        fields(body,"rewardId","requestId");return service.redeem(actor(),integer(body,"rewardId"),string(body,"requestId"));
    }
    @GetMapping("/me/orders") public Object mine() { return service.mine(actor(),null); }
    @GetMapping("/me/orders/{id}") public Object mine(@PathVariable long id) { return service.mine(actor(),id); }
    @GetMapping("/admin/communities/{community}/orders")
    public Object orders(@PathVariable long community) { return service.managedOrders(actor(),community,null); }
    @GetMapping("/admin/communities/{community}/orders/{id}")
    public Object order(@PathVariable long community,@PathVariable long id) { return service.managedOrders(actor(),community,id); }
    @PostMapping("/admin/communities/{community}/orders/{id}/decision")
    public Map<String,Object> decide(@PathVariable long community,@PathVariable long id,@RequestBody JsonNode body) {
        fields(body,"approved","reason");boolean approved=bool(body,"approved");
        return service.transition(actor(),community,id,approved?"READY":"REJECTED",body.has("reason")?string(body,"reason"):null);
    }
    @PostMapping("/admin/communities/{community}/orders/{id}/issue")
    public Map<String,Object> issue(@PathVariable long community,@PathVariable long id) { return service.transition(actor(),community,id,"COMPLETED",null); }
    @PostMapping("/admin/communities/{community}/orders/{id}/cancel")
    public Map<String,Object> cancel(@PathVariable long community,@PathVariable long id,@RequestBody JsonNode body) {
        fields(body,"reason");return service.transition(actor(),community,id,"CANCELLED",string(body,"reason"));
    }
}
