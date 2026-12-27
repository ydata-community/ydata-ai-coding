package com.ydata.aicoding.lab01.solution;

import com.ydata.aicoding.lab01.domain.OrderAction;
import com.ydata.aicoding.lab01.domain.OrderStatus;
import com.ydata.aicoding.lab01.exception.IllegalStateTransitionException;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Explicit table-driven state machine rejecting every unlisted (status, action) pair.
 */
public final class OrderStateMachine {

    private static final Map<OrderStatus, Map<OrderAction, OrderStatus>> TRANSITIONS;

    static {
        Map<OrderStatus, Map<OrderAction, OrderStatus>> table =
                new EnumMap<OrderStatus, Map<OrderAction, OrderStatus>>(OrderStatus.class);

        Map<OrderAction, OrderStatus> fromCreated = new EnumMap<OrderAction, OrderStatus>(OrderAction.class);
        fromCreated.put(OrderAction.APPROVE, OrderStatus.APPROVED);
        fromCreated.put(OrderAction.REJECT, OrderStatus.REJECTED);
        fromCreated.put(OrderAction.CANCEL, OrderStatus.CANCELLED);
        table.put(OrderStatus.CREATED, Collections.unmodifiableMap(fromCreated));

        Map<OrderAction, OrderStatus> fromApproved = new EnumMap<OrderAction, OrderStatus>(OrderAction.class);
        fromApproved.put(OrderAction.START, OrderStatus.PROCESSING);
        fromApproved.put(OrderAction.CANCEL, OrderStatus.CANCELLED);
        table.put(OrderStatus.APPROVED, Collections.unmodifiableMap(fromApproved));

        Map<OrderAction, OrderStatus> fromProcessing = new EnumMap<OrderAction, OrderStatus>(OrderAction.class);
        fromProcessing.put(OrderAction.COMPLETE, OrderStatus.COMPLETED);
        table.put(OrderStatus.PROCESSING, Collections.unmodifiableMap(fromProcessing));

        table.put(OrderStatus.COMPLETED, Collections.<OrderAction, OrderStatus>emptyMap());
        table.put(OrderStatus.CANCELLED, Collections.<OrderAction, OrderStatus>emptyMap());
        table.put(OrderStatus.REJECTED, Collections.<OrderAction, OrderStatus>emptyMap());

        TRANSITIONS = Collections.unmodifiableMap(table);
    }

    private OrderStateMachine() {
    }

    public static OrderStatus nextStatus(OrderStatus fromStatus, OrderAction action) {
        if (fromStatus == null || action == null) {
            throw new IllegalStateTransitionException(fromStatus, action);
        }
        Map<OrderAction, OrderStatus> allowed = TRANSITIONS.get(fromStatus);
        if (allowed == null || !allowed.containsKey(action)) {
            throw new IllegalStateTransitionException(fromStatus, action);
        }
        return allowed.get(action);
    }
}
