package su.nightexpress.excellenteconomy.api.currency;

public interface ExcellentCurrency {
    String getId();
    String getName();
    String getSymbol();
    boolean isPrimary();
    boolean isInteger();
}
