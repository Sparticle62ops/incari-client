package incari.framework.event;

/** Receives {@link Events#TRADES}. */
@FunctionalInterface
public interface TradesListener {

    /** A trade screen's offers arrived or changed. */
    void onTrades(Trades trades);
}
