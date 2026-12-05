package com.gamenews.auth;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface UserRepository extends JpaRepository<UserAccount, Long> {
    Optional<UserAccount> findByEmail(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where u.id = :id")
    Optional<UserAccount> findForModeration(@Param("id") long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from UserAccount u where u.id = :id or u.role = :role order by u.id")
    List<UserAccount> lockTargetAndAdmins(@Param("id") long id, @Param("role") UserAccount.Role role);

    @Query("select u from UserAccount u where (:status is null or u.status = :status) and lower(u.email) like :pattern escape '!'")
    Page<UserAccount> findForAdmin(@Param("status") UserAccount.Status status, @Param("pattern") String pattern, Pageable page);
}
