package me.arycer.stagecraft.script.api;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * The inputs one run is holding. {@link #set} presses or releases through {@code applier}; {@link #releaseAll}
 * releases whatever is still held (run end, failure or cancellation). Not thread-safe: use it from the client thread.
 */
final class HeldInputs {
    private final Set<GameInput> held = EnumSet.noneOf(GameInput.class);
    private final BiConsumer<GameInput, Boolean> applier;

    HeldInputs(BiConsumer<GameInput, Boolean> applier) { this.applier = applier; }

    void set(GameInput input, boolean pressed) {
        if (pressed) held.add(input); else held.remove(input);
        applier.accept(input, pressed);
    }

    List<GameInput> held() { return new ArrayList<>(held); }

    void releaseAll() {
        for (GameInput input : held()) applier.accept(input, false);
        held.clear();
    }
}
