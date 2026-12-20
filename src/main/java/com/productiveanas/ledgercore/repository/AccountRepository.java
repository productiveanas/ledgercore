package com.productiveanas.ledgercore.repository;

import com.productiveanas.ledgercore.domain.Account;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface AccountRepository extends JpaRepository<Account, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.id = :id")
    Optional<Account> findByIdForUpdate(@Param("id") String id);

    @Query("SELECT COALESCE(SUM(a.balanceMinor), 0) FROM Account a WHERE a.id NOT LIKE 'SYS-ISSUANCE-%'")
    long sumCustomerBalances();

    @Query("SELECT COALESCE(SUM(a.balanceMinor), 0) FROM Account a WHERE a.id LIKE 'SYS-ISSUANCE-%'")
    long sumSystemIssuance();
}
