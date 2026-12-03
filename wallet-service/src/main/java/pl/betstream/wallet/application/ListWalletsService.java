package pl.betstream.wallet.application;

import java.util.List;
import java.util.Objects;
import pl.betstream.wallet.application.port.in.ListWallets;
import pl.betstream.wallet.application.port.out.WalletDirectory;
import pl.betstream.wallet.application.port.out.WalletSummary;

public class ListWalletsService implements ListWallets {

    private final WalletDirectory directory;

    public ListWalletsService(WalletDirectory directory) {
        this.directory = Objects.requireNonNull(directory, "directory must not be null");
    }

    @Override
    public List<WalletSummary> recent(int limit) {
        if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between " + MIN_LIMIT + " and " + MAX_LIMIT);
        }
        return directory.findRecent(limit);
    }
}
