// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.exception;

import org.leavesmc.leaves.carpet.script.value.Value;
import org.jspecify.annotations.Nullable;

public class BreakStatement extends ExitStatement {
    public BreakStatement(@Nullable Value value) {
        super(value);
    }
}
