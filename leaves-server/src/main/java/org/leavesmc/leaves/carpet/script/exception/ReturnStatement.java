// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.exception;

import org.leavesmc.leaves.carpet.script.value.Value;

public class ReturnStatement extends ExitStatement {
    public ReturnStatement(Value value) {
        super(value);
    }
}
