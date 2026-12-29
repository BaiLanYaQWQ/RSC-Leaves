// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.exception;

import org.leavesmc.leaves.carpet.script.value.Value;
import org.jspecify.annotations.Nullable;

public class ContinueStatement extends ExitStatement {
    public ContinueStatement(@Nullable Value value) {
        super(value);
    }
}
