package me.arycer.stagecraft.script.api;

import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;

import java.util.Arrays;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

/** The game keys {@code stage.set_input} may hold, by their stable Lua name. */
public enum GameInput {
    FORWARD(o -> o.forwardKey),
    BACK(o -> o.backKey),
    LEFT(o -> o.leftKey),
    RIGHT(o -> o.rightKey),
    JUMP(o -> o.jumpKey),
    SNEAK(o -> o.sneakKey),
    SPRINT(o -> o.sprintKey),
    USE(o -> o.useKey),
    ATTACK(o -> o.attackKey);

    private final Function<GameOptions, KeyBinding> binding;

    GameInput(Function<GameOptions, KeyBinding> binding) { this.binding = binding; }

    /** The Lua-facing name ({@code "forward"}, {@code "jump"}…). */
    public String luaName() { return name().toLowerCase(Locale.ROOT); }

    public KeyBinding binding(GameOptions options) { return binding.apply(options); }

    /** Parses a Lua name; an unknown one fails with the list of valid names. */
    public static GameInput parse(String name) {
        if (name != null) {
            for (GameInput input : values()) if (input.luaName().equals(name)) return input;
        }
        throw new IllegalArgumentException("Unknown input '" + name + "'; valid inputs: " + names());
    }

    public static String names() {
        return Arrays.stream(values()).map(GameInput::luaName).collect(Collectors.joining(", "));
    }
}
