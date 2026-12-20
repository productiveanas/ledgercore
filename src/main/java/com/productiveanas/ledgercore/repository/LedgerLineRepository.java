package com.productiveanas.ledgercore.repository;

import com.productiveanas.ledgercore.domain.Direction;
import com.productiveanas.ledgercore.domain.LedgerLine;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface LedgerLineRepository extends JpaRepository<LedgerLine, String> {

    List<LedgerLine> findByEntryIdOrderByDirectionAsc(String entryId);

    @Query("SELECT COALESCE(SUM(l.amountMinor), 0) FROM LedgerLine l WHERE l.direction = :direction")
    long sumByDirection(@Param("direction") Direction direction);
}
