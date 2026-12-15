package com.main.LinkSphere_Backend.repo;

import com.main.LinkSphere_Backend.models.UrlMapping;
import com.main.LinkSphere_Backend.models.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
public interface UrlMappingRepository extends JpaRepository<UrlMapping, Long> {
    UrlMapping findByShortUrl(String shortUrl);
    List<UrlMapping> findByUser(User user);
    Optional<UrlMapping> findByShortUrlAndUser(String shortUrl, User user);

    // Targeted updates: saving a whole stale entity from an async thread overwrites other threads' changes
    @Modifying
    @Transactional
    @Query("update UrlMapping m set m.clickCount = m.clickCount + 1 where m.id = :id")
    void incrementClickCount(@Param("id") Long id);

    @Modifying
    @Transactional
    @Query("update UrlMapping m set m.active = false where m.id = :id and m.active = true")
    int disableIfActive(@Param("id") Long id);

    @Modifying
    @Transactional
    @Query("update UrlMapping m set m.disabledReason = :reason where m.id = :id and m.active = false")
    void updateDisabledReason(@Param("id") Long id, @Param("reason") String reason);

    @Modifying
    @Transactional
    @Query("update UrlMapping m set m.previewTitle = :title, m.previewDescription = :description where m.id = :id")
    void updatePreview(@Param("id") Long id, @Param("title") String title, @Param("description") String description);
}