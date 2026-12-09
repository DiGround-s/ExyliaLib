package su.nightexpress.excellenteconomy.api.currency.operation;

import java.util.EnumSet;
import java.util.List;

public class OperationContext {
    public final String executor;
    public final EnumSet<NotificationTarget> silenced = EnumSet.noneOf(NotificationTarget.class);

    private OperationContext(String executor) {
        this.executor = executor;
    }

    public static OperationContext custom(String executor) {
        return new OperationContext(executor);
    }

    public OperationContext silentFor(NotificationTarget... targets) {
        silenced.addAll(List.of(targets));
        return this;
    }
}
