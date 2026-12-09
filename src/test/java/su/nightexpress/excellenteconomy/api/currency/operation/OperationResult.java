package su.nightexpress.excellenteconomy.api.currency.operation;

public enum OperationResult {
    SUCCESS, FAILURE;

    public boolean success() {
        return this == SUCCESS;
    }
}
