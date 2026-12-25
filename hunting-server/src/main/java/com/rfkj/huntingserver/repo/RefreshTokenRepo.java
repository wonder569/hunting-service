package com.rfkj.huntingserver.repo;

import com.rfkj.huntingserver.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RefreshTokenRepo extends JpaRepository<RefreshToken, String> {
    // 条件 DELETE 的影响行数是消费凭据；并发读取相同令牌的事务只有一个能删除成功。
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from RefreshToken t where t.tokenHash = :hash")
    int consume(@Param("hash") String hash);
}
