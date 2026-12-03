package pl.betstream.settlement.application.port.out;

import java.util.function.Supplier;

/** Runs work in one database transaction: everything it writes is stored, or nothing is. */
public interface Transactions {

    /** Runs {@code work} in a transaction, committed when it returns and rolled back when it throws. */
    <T> T inTransaction(Supplier<T> work);
}
