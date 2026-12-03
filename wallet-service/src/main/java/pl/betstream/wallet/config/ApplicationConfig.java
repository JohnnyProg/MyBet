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
import pl.betstream.wallet.application.port.out.FundsOutcomes;
import pl.betstream.wallet.application.port.out.IdempotencyStore;
import pl.betstream.wallet.application.port.out.Ledger;
import pl.betstream.wallet.application.port.out.Transactions;
import pl.betstream.wallet.application.port.out.OutboxRecords;
import pl.betstream.wallet.application.port.out.WalletDirectory;
import pl.betstream.wallet.application.port.out.Wallets;

/** Wires the use cases (plain Java) to their ports' adapters. */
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
    DepositService depositService(IdempotencyStore idempotency, Wallets wallets, Ledger ledger,
            Transactions transactions, Clock clock) {
        return new DepositService(idempotency, wallets, ledger, transactions, clock);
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
    ReserveFundsService reserveFundsService(Wallets wallets, Ledger ledger, FundsOutcomes outcomes,
            Transactions transactions, Clock clock) {
        return new ReserveFundsService(wallets, ledger, outcomes, transactions, clock);
    }

    @Bean
    SettleFundsService settleFundsService(Wallets wallets, Ledger ledger, Transactions transactions, Clock clock) {
        return new SettleFundsService(wallets, ledger, transactions, clock);
    }
}
