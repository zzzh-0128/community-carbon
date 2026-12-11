package cn.community.carbon.report;
import cn.community.carbon.notice.NoticeService;
import cn.dev33.satoken.stp.StpUtil;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import static org.springframework.http.HttpStatus.*;
@RestController
@RequestMapping("/api")
public class ReportController {
 private final ReportService reports;private final NoticeService notices;
 public ReportController(ReportService reports,NoticeService notices){this.reports=reports;this.notices=notices;}
 private long actor(){return StpUtil.getLoginIdAsLong();}
 @GetMapping("/admin/communities/{community}/reports")
 public Map<String,Object> community(@PathVariable long community,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to){return reports.report(actor(),community,null,from,to);}
 @GetMapping("/me/reports")
 public Map<String,Object> mine(@RequestParam(required=false) Long membershipId,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to){return reports.report(actor(),null,membershipId,from,to);}
 @GetMapping("/admin/communities/{community}/exports/{kind}")
 public ResponseEntity<byte[]> export(@PathVariable long community,@PathVariable String kind,@RequestParam(required=false) LocalDate from,@RequestParam(required=false) LocalDate to){
  byte[] bytes=reports.export(actor(),community,kind,from,to);
  return ResponseEntity.ok().header("Content-Disposition","attachment; filename=\""+kind+".csv\"").contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(bytes);
 }
 @GetMapping("/admin/communities/{community}/operation-logs") public List<Map<String,Object>> logs(@PathVariable long community){return reports.logs(actor(),community);}
 @GetMapping("/admin/communities/{community}/announcements") public List<Map<String,Object>> announcements(@PathVariable long community){return notices.managed(actor(),community);}
 @GetMapping("/me/announcements") public List<Map<String,Object>> announcements(){return notices.mine(actor());}
 @PostMapping("/admin/communities/{community}/announcements") @ResponseStatus(CREATED)
 public Map<String,Long> create(@PathVariable long community,@Valid @RequestBody NoticeService.Announcement body){return Map.of("id",notices.save(actor(),community,null,body));}
 @PutMapping("/admin/communities/{community}/announcements/{id}") @ResponseStatus(NO_CONTENT)
 public void update(@PathVariable long community,@PathVariable long id,@Valid @RequestBody NoticeService.Announcement body){notices.save(actor(),community,id,body);}
 @PostMapping("/admin/communities/{community}/announcements/{id}/publish") @ResponseStatus(NO_CONTENT)
 public void publish(@PathVariable long community,@PathVariable long id){notices.publish(actor(),community,id);}
 @DeleteMapping("/admin/communities/{community}/announcements/{id}") @ResponseStatus(NO_CONTENT)
 public void delete(@PathVariable long community,@PathVariable long id){notices.delete(actor(),community,id);}
}
