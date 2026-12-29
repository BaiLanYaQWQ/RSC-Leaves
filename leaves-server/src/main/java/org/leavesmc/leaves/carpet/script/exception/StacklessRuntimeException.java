// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.exception;

import org.leavesmc.leaves.carpet.config.modules.GeneralCompatConfig;

/**
 * A type of {@link RuntimeException} that doesn't spend time producing and filling a stacktrace
 */
public abstract class StacklessRuntimeException extends RuntimeException {
    public StacklessRuntimeException() {
        super();
    }

    public StacklessRuntimeException(String message) {
        super(message);
    }

    @Override
    public Throwable fillInStackTrace() {
        if (GeneralCompatConfig.scriptsDebugging) {
            return super.fillInStackTrace();
        }
        return this;
    }
}
