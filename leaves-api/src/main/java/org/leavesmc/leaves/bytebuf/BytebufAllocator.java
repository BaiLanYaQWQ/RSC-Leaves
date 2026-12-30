package org.leavesmc.leaves.bytebuf;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface BytebufAllocator {

    Bytebuf newBytebuf(int size);

    Bytebuf toBytebuf(byte[] bytes);
}
