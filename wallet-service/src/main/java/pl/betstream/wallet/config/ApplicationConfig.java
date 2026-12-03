package pl.betstream.wallet.config;

import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import pl.betstream.wallet.application.DepositService;
import pl.betstream.wallet.application.GetLedgerService;
import pl.betstream.wallet.application.InspectOutboxService;
import pl.betstream.wallet.application.ListWalletsService;
import pl.betstream.wallet.application.GetWalletService;
import pl.betstream.wallet.application.ReserveFundsService;
import pl.betstream.wallet.application.SettleFundsService;
import pl.betstream.wallet.application.port.in.Deposit;
import pl.betstream.wallet.application.port.in.ReserveFunds;
import pl.betstream.wallet.application.port.in.SettleFunds;
import pl.betstream.wallet.application.port.out.FundsOutcomes;
import pl.betstream.wallet.application.port.out.IdempotencyStore;
import pl.betstream.wallet.application.port.out.Ledger;
import pl.betstream.wallet.application.port.out.ProcessedEvents;
import pl.betstream.wallet.application.port.out.Transactions;
import pl.betstream.wallet.application.port.out.OutboxRecords;
import pl.betstream.wallet.application.port.out.WalletDirectory;
import pl.betstream.wallet.application.port.out.Wallets;

/**
 * Wires the use cases (plain Java) to their ports' adapters. The wallet-changing use cases are exposed
 * through {@link ConflictRetry}, so optimistic-lock conflicts are retried before callers see them.
 */
@Configuration
@EnableConfigurationProperties(WalletProperties.class)
public class ApplicationConfig {

    /**
     * UTC, ticking in whole microseconds: PostgreSQL stores timestamps with microsecond precision,
     * so a deposit's {@code createdAt} reads back from the ledger exactly as it was answered.
     */
    @Bean
    Clock clock() {
        return Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000));
    }

    @Bean
    ConflictRetry conflictRetry(WalletProperties properties) {
        return new ConflictRetry(properties.conflictRetry());
    }

    @Bean
    Deposit deposit(IdempotencyStore idempotency, Wallets wallets, Ledger ledger, Transactions transactions,
            Clock clock, ConflictRetry retry) {
        DepositService service = new DepositService(idempotency, wallets, ledger, transactions, clock);
        return (userId, key, amount) -> retry.run(() -> service.deposit(userId, key, amount));
    }

    @Bean
    GetWalletService getWalletService(Wallets wallets) {
        return new GetWalletService(wallets);
    }

    @Bean
    GetLedgerService getLedgerService(Wallets wallets, Ledger ledger) {
        return new GetLedgerService(wallets, ledger);
    }

    @Bean
    ListWalletsService listWalletsService(WalletDirectory walletDirectory) {
        return new ListWalletsService(walletDirectory);
    }

    @Bean
    InspectOutboxService inspectOutboxService(OutboxRecords outboxRecords) {
        return new InspectOutboxService(outboxRecords);
    }

    @Bean
    ReserveFunds reserveFunds(Wallets wallets, Ledger ledger, FundsOutcomes outcomes,
            ProcessedEvents processedEvents, Transactions transactions, Clock clock, ConflictRetry retry) {
        ReserveFundsService service =
                new ReserveFundsService(wallets, ledger, outcomes, processedEvents, transactions, clock);
        return (eventId, betId, userId, stake) -> retry.run(() -> service.reserve(eventId, betId, userId, stake));
    }

    @Bean
    SettleFunds settleFunds(Wallets wallets, Ledger ledger, ProcessedEvents processedEvents,
            Transactions transactions, Clock clock, ConflictRetry retry) {
        SettleFundsService service = new SettleFundsService(wallets, ledger, processedEvents, transactions, clock);
        return (eventId, betId, userId, result, payout) ->
                retry.run(() -> service.settle(eventId, betId, userId, result, payout));
    }
}
