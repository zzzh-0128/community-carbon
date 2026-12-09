package cn.community.carbon.proof;

import cn.community.carbon.claim.ClaimService;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
public class ProofController {
    private final ClaimService claims;
    public ProofController(ClaimService claims) { this.claims=claims; }
    @GetMapping("/api/proofs/{id}")
    public ResponseEntity<byte[]> proof(@PathVariable long id) {
        var image=claims.proof(StpUtil.getLoginIdAsLong(),id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Content-Type-Options","nosniff")
            .contentType(MediaType.parseMediaType(image.mediaType())).body(image.content());
    }
}
