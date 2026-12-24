package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.Account;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface AccountRepo extends JpaRepository<Account, Integer>, JpaSpecificationExecutor<Account> {

    boolean existsByAccountNumber(String accountNumber);

    boolean existsByAccountNumberAndRelateChannel(String accountNumber, Integer relateChannel);

    boolean existsByAccountNumberAndIdNot(String accountNumber, Integer id);

    boolean existsByRelateChannel(Integer channelId);

    boolean existsByRelateEdgeNode(Integer edgeNodeId);

    List<Account> findByRelateChannelOrderByIdAsc(Integer channelId);

    /** 同一手机号可能在多个渠道下各有一条账号记录，按 id 稳定排序后逐条匹配渠道。 */
    List<Account> findByAccountNumberOrderByIdAsc(String accountNumber);

    /** 还有聊天道具的账号（chatProps 为 null 视为没有道具）。 */
    List<Account> findByChatPropsGreaterThanOrderByIdAsc(Integer minChatProps);

    /**
     * 原子扣减道具：只有余量足够时才更新，返回受影响行数（0 表示余量不足或账号不存在）。
     * 用条件更新而不是「读-改-写」，避免并发调度把道具扣成负数。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Account a set a.chatProps = a.chatProps - :num "
            + "where a.id = :id and a.chatProps is not null and a.chatProps >= :num")
    int consumeChatProps(@Param("id") Integer id, @Param("num") Integer num);

    /** 原子回补道具（执行失败退还）。chatProps 为 null 时先置 0 再回补。 */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Account a set a.chatProps = coalesce(a.chatProps, 0) + :num where a.id = :id")
    int restoreChatProps(@Param("id") Integer id, @Param("num") Integer num);
}