// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.argument;

public abstract class Argument {
    public final int offset;

    protected Argument(int offset) {
        this.offset = offset;
    }
}
