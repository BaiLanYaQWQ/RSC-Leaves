// Adapted from gnembon/fabric-carpet via Lophine be99dfe. See assets/carpet/script-NOTICE.txt.
package org.leavesmc.leaves.carpet.script.value;

import org.leavesmc.leaves.carpet.script.exception.InternalExpressionException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.Tag;

public class FunctionAnnotationValue extends Value {
    public enum Type {
        GLOBAL, VARARG
    }

    public Type type;

    public FunctionAnnotationValue(Value variable, Type type) {
        if (variable.boundVariable == null) {
            throw new InternalExpressionException("You can only borrow variables from the outer scope");
        }
        this.boundVariable = variable.boundVariable;
        this.type = type;
    }

    @Override
    public String getString() {
        return boundVariable;
    }

    @Override
    public boolean getBoolean() {
        return false;
    }

    @Override
    public int hashCode() {
        throw new UnsupportedOperationException("Global value cannot be used as a map key");
    }

    @Override
    public Tag toTag(boolean force, RegistryAccess regs) {
        throw new UnsupportedOperationException("Global value cannot be serialized to the tag");
    }
}
