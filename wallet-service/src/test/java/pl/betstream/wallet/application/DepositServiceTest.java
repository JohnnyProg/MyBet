package pl.betstream.wallet.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.betstream.wallet.application.port.in.Deposit.DepositResult;
import pl.betstream.wallet.domain.LedgerEntry;
import pl.betstream.wallet.domain.LedgerEntryType;
import pl.betstream.wallet.domain.Wallet;

class DepositServiceTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID OTHER_USER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");
    private static final String KEY = "key-1";

    private final InMemoryIdempotencyStore idempotency = new InMemoryIdempotencyStore();
    private final InMemoryWallets wallets = new InMemoryWallets();
    private final InMemoryLedger ledger = new InMemoryLedger();
    private final InMemoryTransactions transactions = new InMemoryTransactions();
    private final DepositService service = new DepositService(idempotency, wallets, ledger, transactions,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void registerFakes() {
        transactions.register(wallets, ledger);
    }

    private Wallet wallet(UUID user) {
        return wallets.find(user).orElseThrow();
    }

    private void assertKeyFree() {
        assertThat(idempotency.entry(KEY)).isEmpty();
    }

    // --- Happy path ---

    @Test
    void firstDepositOpensTheWalletAndWritesOneLedgerEntry() {
        DepositResult result = service.deposit(USER, KEY, new BigDecimal("50"));

        assertThat(result).isEqualTo(new DepositResult(DepositService.depositId(KEY), USER,
                new BigDecimal("50.00"), NOW));
        assertThat(wallet(USER).available()).isEqualTo(new BigDecimal("50.00"));
        assertThat(wallet(USER).reserved()).isEqualTo(new BigDecimal("0.00"));
        assertThat(ledger.entries()).containsExactly(LedgerEntry.deposit(result.depositId(), USER,
                new BigDecimal("50"), NOW));
        assertThat(transactions.committed).isEqualTo(1);
        assertThat(idempotency.entry(KEY)).hasValueSatisfying(e -> assertThat(e.result()).isEqualTo(result));
    }

    @Test
    void depositIntoAnExistingWalletAddsToAvailable() {
        wallets.put(Wallet.open(USER).deposit(new BigDecimal("20")));

        service.deposit(USER, KEY, new BigDecimal("100"));

        assertThat(wallet(USER).available()).isEqualTo(new BigDecimal("120.00"));
        assertThat(ledger.entries()).singleElement()
                .satisfies(e -> assertThat(e.type()).isEqualTo(LedgerEntryType.DEPOSIT));
    }

    @Test
    void depositIdIsDeterministicPerKey() {
        assertThat(DepositService.depositId("k")).isEqualTo(DepositService.depositId("k"))
                .isNotEqualTo(DepositService.depositId("k2"));
    }

    // --- Idempotency ---

    @Test
    void sameRequestIsReplayedAndCreditedOnce() {
        DepositResult first = service.deposit(USER, KEY, new BigDecimal("100"));
        DepositResult second = service.deposit(USER, KEY, new BigDecimal("100.00"));

        assertThat(second).isEqualTo(first);
        assertThat(wallet(USER).available()).isEqualTo(new BigDecimal("100.00"));
        assertThat(ledger.entries()).hasSize(1);
    }

    @Test
    void keyReusedForAnotherAmountIsRefused() {
        service.deposit(USER, KEY, new BigDecimal("100"));

        assertThatThrownBy(() -> service.deposit(USER, KEY, new BigDecimal("200")))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(wallet(USER).available()).isEqualTo(new BigDecimal("100.00"));
    }

    @Test
    void keyReusedForAnotherUserIsRefused() {
        service.deposit(USER, KEY, new BigDecimal("100"));

        assertThatThrownBy(() -> service.deposit(OTHER_USER, KEY, new BigDecimal("100")))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(wallets.find(OTHER_USER)).isEmpty();
    }

    @Test
    void requestInProgressIsRefused() {
        idempotency.claim(KEY, DepositService.fingerprint(USER, new BigDecimal("100.00")));

        assertThatThrownBy(() -> service.deposit(USER, KEY, new BigDecimal("100")))
                .isInstanceOf(RequestInProgressException.class);
        assertThat(wallets.find(USER)).isEmpty();
    }

    @Test
    void redisDownIsServiceUnavailableAndCreditsNothing() {
        idempotency.claimFailure = new ServiceUnavailableException("redis down", null);

        assertThatThrownBy(() -> service.deposit(USER, KEY, new BigDecimal("100")))
                .isInstanceOf(ServiceUnavailableException.class);
        assertThat(wallets.find(USER)).isEmpty();
        assertThat(ledger.entries()).isEmpty();
    }

    // --- Failures after the claim ---

    @Test
    void concurrentUpdateReleasesTheKeyAndChangesNothing() {
        wallets.put(Wallet.open(USER));
        wallets.saveFailure = new ConcurrentWalletUpdateException(USER, null);

        assertThatThrownBy(() -> service.deposit(USER, KEY, new BigDecimal("100")))
                .isInstanceOf(ConcurrentWalletUpdateException.class);

        assertKeyFree();
        assertThat(wallet(USER).available()).isEqualTo(new BigDecimal("0.00"));
        assertThat(ledger.entries()).isEmpty();
        assertThat(transactions.rolledBack).isEqualTo(1);
    }

    @Test
    void refusedRequestCanBeRetriedWithTheSameKey() {
        wallets.put(Wallet.open(USER));
        wallets.saveFailure = new ConcurrentWalletUpdateException(USER, null);
        assertThatThrownBy(() -> service.deposit(USER, KEY, new BigDecimal("100")));

        DepositResult retried = service.deposit(USER, KEY, new BigDecimal("100"));

        assertThat(retried.amount()).isEqualTo(new BigDecimal("100.00"));
        assertThat(wallet(USER).available()).isEqualTo(new BigDecimal("100.00"));
    }

    @Test
    void anyFailureAfterTheClaimReleasesTheKey() {
        wallets.saveFailure = new IllegalStateException("database down");

        assertThatThrownBy(() -> service.deposit(USER, KEY, new BigDecimal("100")))
                .hasMessage("database down");
        assertKeyFree();
    }

    @Test
    void failedReleaseIsSuppressedNotThrown() {
        InMemoryIdempotencyStore failingRelease = new InMemoryIdempotencyStore() {
            @Override
            public synchronized void release(String key, String fingerprint) {
                throw new ServiceUnavailableException("redis down", null);
            }
        };
        DepositService withFailingRelease = new DepositService(failingRelease, wallets, ledger, transactions,
                Clock.fixed(NOW, ZoneOffset.UTC));
        wallets.saveFailure = new IllegalStateException("database down");

        assertThatThrownBy(() -> withFailingRelease.deposit(USER, KEY, new BigDecimal("100")))
                .hasMessage("database down")
                .satisfies(e -> assertThat(e.getSuppressed()).hasSize(1));
    }

    // --- Ledger primary key as backstop when the key was lost ---

    @Test
    void lostKeyReplaysTheStoredDeposit() {
        DepositResult first = service.deposit(USER, KEY, new BigDecimal("100"));
        idempotency.forget(KEY);

        DepositResult again = service.deposit(USER, KEY, new BigDecimal("100"));

        assertThat(again).isEqualTo(first);
        assertThat(wallet(USER).available()).isEqualTo(new BigDecimal("100.00"));
        assertThat(ledger.entries()).hasSize(1);
        assertThat(idempotency.entry(KEY)).hasValueSatisfying(e -> assertThat(e.result()).isEqualTo(first));
    }

    @Test
    void lostKeyReusedForAnotherAmountIsRefused() {
        service.deposit(USER, KEY, new BigDecimal("100"));
        idempotency.forget(KEY);

        assertThatThrownBy(() -> service.deposit(USER, KEY, new BigDecimal("200")))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(wallet(USER).available()).isEqualTo(new BigDecimal("100.00"));
        assertKeyFree();
    }

    // --- Validation ---

    @Test
    void invalidAmountIsRefusedBeforeClaimingTheKey() {
        assertThatThrownBy(() -> service.deposit(USER, KEY, new BigDecimal("1000000.01")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("amount ");
        assertKeyFree();
        assertThat(wallets.find(USER)).isEmpty();
    }

    @Test
    void fingerprintIgnoresAmountNotation() {
        assertThat(DepositService.fingerprint(USER, new BigDecimal("100")))
                .isEqualTo(DepositService.fingerprint(USER, new BigDecimal("100.00")))
                .isNotEqualTo(DepositService.fingerprint(USER, new BigDecimal("100.01")))
                .isNotEqualTo(DepositService.fingerprint(OTHER_USER, new BigDecimal("100")))
                .hasSize(64);
    }
}
