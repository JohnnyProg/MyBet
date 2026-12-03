package pl.betstream.wallet.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import pl.betstream.wallet.application.port.in.Deposit;
import pl.betstream.wallet.application.port.out.IdempotencyStore;
import pl.betstream.wallet.application.port.out.IdempotencyStore.Claimed;
import pl.betstream.wallet.application.port.out.IdempotencyStore.Completed;
import pl.betstream.wallet.application.port.out.IdempotencyStore.InProgress;
import pl.betstream.wallet.application.port.out.IdempotencyStore.Mismatch;
import pl.betstream.wallet.application.port.out.Ledger;
import pl.betstream.wallet.application.port.out.LedgerEntryAlreadyExistsException;
import pl.betstream.wallet.application.port.out.Transactions;
import pl.betstream.wallet.application.port.out.Wallets;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.Money;
import pl.betstream.wallet.domain.Wallet;

/**
 * Deposits: idempotency claim → one transaction (open the wallet if missing, credit it, append the
 * {@code DEPOSIT} ledger entry) → complete the claim. Any failure after the claim releases it, so a
 * refused request can be retried with the same key.
 *
 * <p>The deposit id is derived from the idempotency key, so even when the key is lost from the store
 * a retry cannot credit twice: its ledger insert hits the primary key and the stored deposit is
 * replayed.
 */
public class DepositService implements Deposit {

    private static final Logger log = LoggerFactory.getLogger(DepositService.class);

    private final IdempotencyStore idempotency;
    private final Wallets wallets;
    private final Ledger ledger;
    private final Transactions transactions;
    private final Clock clock;

    public DepositService(IdempotencyStore idempotency, Wallets wallets, Ledger ledger, Transactions transactions,
            Clock clock) {
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency must not be null");
        this.wallets = Objects.requireNonNull(wallets, "wallets must not be null");
        this.ledger = Objects.requireNonNull(ledger, "ledger must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public DepositResult deposit(UUID userId, String idempotencyKey, BigDecimal amount) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        BigDecimal valid = Money.requireDeposit("amount", amount);
        String fingerprint = fingerprint(userId, valid);
        switch (idempotency.claim(idempotencyKey, fingerprint)) {
            case Completed completed -> {
                return completed.result();
            }
            case InProgress ignored -> throw new RequestInProgressException(idempotencyKey);
            case Mismatch ignored -> throw new IdempotencyKeyReusedException(idempotencyKey);
            case Claimed ignored -> {
                // ours: continue below
            }
        }
        try {
            DepositResult result = depositClaimed(userId, idempotencyKey, valid);
            idempotency.complete(idempotencyKey, fingerprint, result);
            return result;
        } catch (RuntimeException e) {
            release(idempotencyKey, fingerprint, e);
            throw e;
        }
    }

    private DepositResult depositClaimed(UUID userId, String idempotencyKey, BigDecimal amount) {
        UUID depositId = depositId(idempotencyKey);
        Instant now = clock.instant();
        try {
            transactions.inTransaction(() -> {
                wallets.openIfMissing(userId, now);
                Wallet wallet = wallets.find(userId)
                        .orElseThrow(() -> new IllegalStateException("wallet of user " + userId + " not opened"));
                wallets.save(wallet.deposit(amount));
                ledger.append(LedgerEntry.deposit(depositId, userId, amount, now));
                return null;
            });
            return new DepositResult(depositId, userId, amount, now);
        } catch (LedgerEntryAlreadyExistsException e) {
            return replayStored(idempotencyKey, depositId, userId, amount, e);
        }
    }

    /** The key was lost but the deposit it made exists: replay it if it is the same deposit. */
    private DepositResult replayStored(String idempotencyKey, UUID depositId, UUID userId, BigDecimal amount,
            LedgerEntryAlreadyExistsException e) {
        LedgerEntry stored = ledger.findById(depositId).orElseThrow(() -> e);
        if (!stored.userId().equals(userId) || stored.amount().compareTo(amount) != 0) {
            throw new IdempotencyKeyReusedException(idempotencyKey);
        }
        log.info("Deposit {} already stored for idempotency key '{}': replaying it", depositId, idempotencyKey);
        return new DepositResult(stored.id(), stored.userId(), stored.amount(), stored.createdAt());
    }

    private void release(String key, String fingerprint, RuntimeException cause) {
        try {
            idempotency.release(key, fingerprint);
        } catch (RuntimeException releaseFailure) {
            cause.addSuppressed(releaseFailure);
            log.warn("Could not release idempotency key '{}'; it expires with its in-progress TTL", key,
                    releaseFailure);
        }
    }

    /** The deposit id for an idempotency key: a name-based (v3) UUID of {@code "deposit:" + key}. */
    static UUID depositId(String idempotencyKey) {
        return UUID.nameUUIDFromBytes(("deposit:" + idempotencyKey).getBytes(StandardCharsets.UTF_8));
    }

    /** SHA-256 (hex) of {@code userId|amount} with the amount at scale 2, so 100 and 100.00 are the same request. */
    static String fingerprint(UUID userId, BigDecimal amount) {
        String canonical = userId + "|" + amount.setScale(Money.SCALE).toPlainString();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
