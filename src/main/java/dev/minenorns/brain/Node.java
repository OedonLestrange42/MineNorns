package dev.minenorns.brain;

import java.util.function.Predicate;

/**
 * Reactive behavior tree. Each tick starts at the root, so a higher-priority
 * guard can interrupt a running action immediately. Put progress in the NPC's
 * context, never on a node shared by multiple NPCs.
 */
@FunctionalInterface
public interface Node<C> {
    enum Status { SUCCESS, FAILURE, RUNNING }

    Status tick(C context);

    static <C> Node<C> condition(Predicate<C> check) {
        return context -> check.test(context) ? Status.SUCCESS : Status.FAILURE;
    }

    /** Try children in order until one succeeds or is running. */
    @SafeVarargs
    static <C> Node<C> selector(Node<C>... children) {
        return context -> {
            for (Node<C> child : children) {
                Status result = child.tick(context);
                if (result != Status.FAILURE) return result;
            }
            return Status.FAILURE;
        };
    }

    /** Run children in order while each succeeds. */
    @SafeVarargs
    static <C> Node<C> sequence(Node<C>... children) {
        return context -> {
            for (Node<C> child : children) {
                Status result = child.tick(context);
                if (result != Status.SUCCESS) return result;
            }
            return Status.SUCCESS;
        };
    }
}
