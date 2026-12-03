package pl.betstream.wallet.adapters.outbound.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SpringDataWalletRepository extends JpaRepository<WalletEntity, UUID> {

    /** Inserts an empty wallet; a concurrent or earlier insert for the same user wins silently. */
    @Modifying
    @Query(value = """
            INSERT INTO wallets (user_id, available, reserved, version, created_at)
            VALUES (:userId, 0, 0, 0, :now)
            ON CONFLICT (user_id) DO NOTHING""", nativeQuery = true)
    int insertIfMissing(@Param("userId") UUID userId, @Param("now") Instant now);

    /** Newest wallets first (inspection only). */
    List<WalletEntity> findAllByOrderByCreatedAtDescUserIdDesc(Pageable page);
}
