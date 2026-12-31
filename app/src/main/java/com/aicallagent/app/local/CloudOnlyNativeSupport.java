package com.aicallagent.app.local;

import java.io.File;
import java.util.function.BooleanSupplier;

/** This build selects DeepSeek; the original LiteRT driver remains in upstream source. */
final class LiteRtModelDriver implements LocalModelSession.Driver {
    LiteRtModelDriver(File cache) { }
    public void load(File model, boolean gpu) throws ReplyFailure { throw new ReplyFailure("LOAD_FAILED"); }
    public String generate(ReplyRequest request, BooleanSupplier cancelled) throws ReplyFailure {
        throw new ReplyFailure("GENERATION_FAILED");
    }
    public void cancel() { }
    public void close() { }
}
