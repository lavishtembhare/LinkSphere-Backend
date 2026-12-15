package com.main.LinkSphere_Backend.repo;

import com.main.LinkSphere_Backend.models.RefreshToken;
import com.main.LinkSphere_Backend.models.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {
    Optional<RefreshToken> findByToken(String token);
    boolean existsByUserUsernameAndCurrentAccessToken(String username, String currentAccessToken);
    @Modifying
    int deleteByUser(User user);

    @Modifying
    @Transactional
    @Query("delete from RefreshToken r where r.expiryDate < :now")
    int deleteExpired(@Param("now") LocalDateTime now);
}