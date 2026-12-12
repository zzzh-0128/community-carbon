package cn.community.carbon.reward;

import cn.community.carbon.community.CommunityApplicationService;
import cn.community.carbon.points.LedgerService;
import cn.community.carbon.proof.ClaimImage;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class RedemptionService {
    public record Reward(String name,String description,long points,long stock,boolean onShelf,String instructions,Long expectedStock) {}
    private final JdbcTemplate db;
    private final cn.community.carbon.audit.AuditService audit;
    private final CommunityApplicationService communities;
    private final LedgerService ledger;
    public RedemptionService(JdbcTemplate db,CommunityApplicationService communities,LedgerService ledger,cn.community.carbon.audit.AuditService audit) { this.audit=audit;
        this.db=db;this.communities=communities;this.ledger=ledger;
    }
    private static final String REWARDS="""
        SELECT id,community_id AS communityId,name,description,points,stock,on_shelf AS onShelf,instructions,
          (image_content IS NOT NULL) AS hasImage FROM reward
        """;
    private static final String ORDERS="""
        SELECT o.id,o.account_id AS accountId,o.membership_id AS membershipId,o.community_id AS communityId,
          o.reward_id AS rewardId,o.request_id AS requestId,o.reward_name AS rewardName,o.points,o.instructions,
          o.status,o.created_at AS createdAt,o.updated_at AS updatedAt,u.username,u.display_name AS displayName
        FROM reward_order o JOIN carbon_account u ON u.id=o.account_id
        """;
    private long number(Map<String,Object> row,String key) { return ((Number)row.get(key)).longValue(); }
    private Map<String,Object> required(List<Map<String,Object>> rows) {
        if(rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.getFirst();
    }
    private void text(String value,int max) {
        if(value==null || value.isBlank() || value.length()>max) throw new ResponseStatusException(BAD_REQUEST);
    }
    private long lockResident(long actor) {
        var rows=db.queryForList("SELECT membership_id FROM resident_affiliation WHERE account_id=? FOR UPDATE",actor);
        if(rows.isEmpty()) throw new ResponseStatusException(FORBIDDEN);
        cn.community.carbon.account.ActiveAccounts.require(db,actor);
        Object membership=rows.getFirst().get("membership_id");
        return membership==null?0:((Number)membership).longValue();
    }
    private long currentCommunity(long actor) {
        var rows=db.queryForList("""
            SELECT m.community_id FROM resident_affiliation a JOIN membership m ON m.id=a.membership_id
            WHERE a.account_id=? AND m.ended_at IS NULL
            """,Long.class,actor);
        if(rows.isEmpty()) throw new ResponseStatusException(FORBIDDEN,"请先加入社区");
        return rows.getFirst();
    }
    public List<Map<String,Object>> managedRewards(long actor,long community) {
        communities.requireAdmin(actor,community);
        return db.queryForList(REWARDS+" WHERE community_id=? ORDER BY id DESC",community);
    }
    public List<Map<String,Object>> catalog(long actor,Long id) {
        long community=currentCommunity(actor);
        var rows=id==null?db.queryForList(REWARDS+" WHERE community_id=? AND on_shelf=TRUE ORDER BY id DESC",community)
            :db.queryForList(REWARDS+" WHERE community_id=? AND id=? AND on_shelf=TRUE",community,id);
        if(id!=null && rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows;
    }
    @Transactional
    public Map<String,Long> saveReward(long actor,long community,Long id,Reward reward) {
        communities.requireAdmin(actor,community);
        text(reward.name(),120);text(reward.description(),2000);text(reward.instructions(),2000);
        if(reward.points()<1 || reward.stock()<0) throw new ResponseStatusException(BAD_REQUEST);
        if(id==null) {
            db.update("INSERT INTO reward(community_id,name,description,points,stock,on_shelf,instructions) VALUES(?,?,?,?,?,?,?)",
                community,reward.name().strip(),reward.description().strip(),reward.points(),reward.stock(),reward.onShelf(),reward.instructions().strip());
            id=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        } else {
            var current=required(db.queryForList("SELECT stock FROM reward WHERE id=? AND community_id=? FOR UPDATE",id,community));
            if(reward.expectedStock()==null || reward.expectedStock()<0) throw new ResponseStatusException(BAD_REQUEST,"请提供编辑前的库存");
            if(number(current,"stock")!=reward.expectedStock()) throw new ResponseStatusException(CONFLICT,"库存已变化，请刷新后重新编辑");
            db.update("UPDATE reward SET name=?,description=?,points=?,stock=?,on_shelf=?,instructions=? WHERE id=?",
                reward.name().strip(),reward.description().strip(),reward.points(),reward.stock(),reward.onShelf(),reward.instructions().strip(),id);
        }
        audit.record(actor,community,"REWARD_SAVE","REWARD",id,"维护奖品");return Map.of("id",id);
    }
    @Transactional
    public void shelf(long actor,long community,long id,boolean onShelf) {
        communities.requireAdmin(actor,community);
        required(db.queryForList("SELECT id FROM reward WHERE id=? AND community_id=? FOR UPDATE",id,community));
        db.update("UPDATE reward SET on_shelf=? WHERE id=?",onShelf,id);audit.record(actor,community,"REWARD_SHELF","REWARD",id,onShelf?"上架":"下架");
    }
    @Transactional
    public void saveImage(long actor,long community,long id,ClaimImage image) {
        communities.requireAdmin(actor,community);
        if(db.update("UPDATE reward SET image_type=?,image_content=? WHERE id=? AND community_id=?",image.mediaType(),image.content(),id,community)!=1)
            throw new ResponseStatusException(NOT_FOUND);
        audit.record(actor,community,"REWARD_IMAGE_UPDATE","REWARD",id,"更新奖品图片");
    }
    public ClaimImage image(long actor,long id) {
        var reward=required(db.queryForList("SELECT community_id FROM reward WHERE id=?",id));
        long community=number(reward,"community_id");
        boolean admin=!db.queryForList("SELECT 1 FROM community_admin WHERE account_id=? AND community_id=?",actor,community).isEmpty();
        if(!admin && currentCommunity(actor)!=community) throw new ResponseStatusException(FORBIDDEN);
        var row=required(db.queryForList("SELECT image_type,image_content FROM reward WHERE id=? AND image_content IS NOT NULL",id));
        return new ClaimImage((String)row.get("image_type"),(byte[])row.get("image_content"));
    }

    @Transactional
    public Map<String,Object> redeem(long actor,long rewardId,String request) {
        text(request,80);
        if(rewardId<1) throw new ResponseStatusException(BAD_REQUEST);
        long membership=lockResident(actor);
        // Retry is tied to the account, before checking mutable membership, shelf or stock.
        // This is the first consistent read, after acquiring the per-account lock. No other
        // redemption for this account can commit while we hold it. Locking a missing key
        // would instead gap-lock other accounts' inserts and deadlock final-stock contenders.
        var previous=db.queryForList("SELECT id,reward_id FROM reward_order WHERE account_id=? AND request_id=?",actor,request);
        if(!previous.isEmpty()) {
            var existing=previous.getFirst();
            if(number(existing,"reward_id")!=rewardId) throw new ResponseStatusException(CONFLICT,"请求编号已用于其他奖品");
            return detail(number(existing,"id"),true);
        }
        if(membership==0) throw new ResponseStatusException(FORBIDDEN,"请先加入社区");
        long community=db.queryForObject("SELECT community_id FROM membership WHERE id=? AND ended_at IS NULL FOR UPDATE",Long.class,membership);
        var reward=required(db.queryForList("SELECT id,community_id,name,points,stock,on_shelf,instructions FROM reward WHERE id=? FOR UPDATE",rewardId));
        if(number(reward,"community_id")!=community) throw new ResponseStatusException(NOT_FOUND);
        if(!Boolean.TRUE.equals(reward.get("on_shelf")) || number(reward,"stock")==0)
            throw new ResponseStatusException(CONFLICT,"奖品已下架或库存不足");
        long points=number(reward,"points");
        db.update("INSERT INTO reward_order(account_id,membership_id,community_id,reward_id,request_id,reward_name,points,instructions) VALUES(?,?,?,?,?,?,?,?)",
            actor,membership,community,rewardId,request,reward.get("name"),points,reward.get("instructions"));
        long id=db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        ledger.post(actor,membership,community,"REDEMPTION",id,null,-points,BigDecimal.ZERO,0,"兑换奖品",actor);
        db.update("UPDATE reward SET stock=stock-1 WHERE id=?",rewardId);
        history(id,community,null,"PENDING",actor,"兑换提交");
        return detail(id,true);
    }
    private void history(long id,long community,String from,String to,long actor,String reason) {
        db.update("INSERT INTO reward_order_history(order_id,community_id,from_status,to_status,operator_id,reason) VALUES(?,?,?,?,?,?)",id,community,from,to,actor,reason);audit.record(actor,community,"ORDER_"+to,"ORDER",id,reason);
    }
    private Map<String,Object> detail(long id,boolean locking) {
        var row=new LinkedHashMap<>(required(db.queryForList(ORDERS+" WHERE o.id=?"+(locking?" FOR UPDATE":""),id)));
        // A current shared read includes a preceding committed transition without
        // upgrading the operator FK shared lock held by independent approvals.
        row.put("history",db.queryForList("""
            SELECT h.id,h.from_status AS fromStatus,h.to_status AS toStatus,h.operator_id AS operatorId,
              u.display_name AS operatorName,h.reason,h.created_at AS createdAt
            FROM reward_order_history h JOIN carbon_account u ON u.id=h.operator_id WHERE h.order_id=? ORDER BY h.id
            """+(locking?" FOR SHARE":""),id));
        return row;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object mine(long actor,Long id) {
        if(id==null) return db.queryForList(ORDERS+" WHERE o.account_id=? ORDER BY o.id DESC",actor);
        required(db.queryForList("SELECT id FROM reward_order WHERE id=? AND account_id=?",id,actor));
        return detail(id,false);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Object managedOrders(long actor,long community,Long id) {
        communities.requireAdmin(actor,community);
        if(id==null) return db.queryForList(ORDERS+" WHERE o.community_id=? ORDER BY o.id DESC",community);
        required(db.queryForList("SELECT id FROM reward_order WHERE id=? AND community_id=?",id,community));
        return detail(id,false);
    }
    @Transactional
    public Map<String,Object> transition(long actor,long community,long id,String action,String reason) {
        communities.requireAdmin(actor,community);
        if(Set.of("REJECTED","CANCELLED").contains(action)) text(reason,500);
        String note=reason==null?"":reason.strip();
        // Same lock order as redemption and future transfers: resident, order, reward, ledger.
        var owner=required(db.queryForList("SELECT account_id FROM reward_order WHERE id=? AND community_id=?",id,community));
        long resident=number(owner,"account_id");lockResident(resident);
        var order=required(db.queryForList("SELECT * FROM reward_order WHERE id=? AND community_id=? FOR UPDATE",id,community));
        String before=(String)order.get("status");
        if(before.equals(action) || (action.equals("READY") && before.equals("COMPLETED"))) return detail(id,true);
        boolean valid=switch(action) {
            case "READY","REJECTED" -> before.equals("PENDING");
            case "COMPLETED" -> before.equals("READY");
            case "CANCELLED" -> before.equals("PENDING") || before.equals("READY");
            default -> false;
        };
        if(!valid) throw new ResponseStatusException(CONFLICT,"订单状态不允许此操作");
        if(action.equals("REJECTED") || action.equals("CANCELLED")) {
            long reward=number(order,"reward_id");
            db.queryForObject("SELECT id FROM reward WHERE id=? FOR UPDATE",Long.class,reward);
            ledger.post(resident,number(order,"membership_id"),community,"REDEMPTION_REFUND",id,null,number(order,"points"),BigDecimal.ZERO,0,note,actor);
            db.update("UPDATE reward SET stock=stock+1 WHERE id=?",reward);
        }
        db.update("UPDATE reward_order SET status=? WHERE id=?",action,id);
        history(id,community,before,action,actor,note);
        return detail(id,true);
    }
}





