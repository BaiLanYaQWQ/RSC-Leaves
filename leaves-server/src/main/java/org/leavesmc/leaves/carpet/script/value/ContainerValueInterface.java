// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.value;

public interface ContainerValueInterface {
    boolean put(Value where, Value value);

    default boolean put(Value where, Value value, Value conditions) {
        return put(where, value);
    }

    Value get(Value where);

    boolean has(Value where);

    boolean delete(Value where);
}
