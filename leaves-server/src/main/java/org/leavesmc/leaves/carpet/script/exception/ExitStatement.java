// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.exception;

import org.leavesmc.leaves.carpet.script.value.Value;
import org.jspecify.annotations.Nullable;

/* Exception thrown to terminate execution mid expression (aka return statement) */
public class ExitStatement extends StacklessRuntimeException {
    public final @Nullable Value retval;

    public ExitStatement(@Nullable Value value) {
        retval = value;
    }
}
