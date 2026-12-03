package pl.betstream.wallet.adapters.outbound.persistence;

import java.util.List;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import pl.betstream.wallet.application.port.out.WalletDirectory;
import pl.betstream.wallet.application.port.out.WalletSummary;

/** {@link WalletDirectory} on {@code wallets} of wallet_db; plain reads, no locks. */
@Repository
public class JpaWalletDirectory implements WalletDirectory {

    private final SpringDataWalletRepository wallets;

    public JpaWalletDirectory(SpringDataWalletRepository wallets) {
        this.wallets = wallets;
    }

    @Override
    @Transactional(readOnly = true)
    public List<WalletSummary> findRecent(int limit) {
        return wallets.findAllByOrderByCreatedAtDescUserIdDesc(PageRequest.of(0, limit)).stream()
                .map(WalletEntity::toSummary).toList();
    }
}
