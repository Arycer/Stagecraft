package me.arycer.stagecraft.script.api;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameInputTest {
    @Test void namesRoundTripAndCoverTheDocumentedKeys() {
        for (String name : List.of("forward", "back", "left", "right", "jump", "sneak", "sprint", "use", "attack"))
            assertEquals(name, GameInput.parse(name).luaName());
    }

    @Test void unknownNamesListTheValidOnes() {
        var error = assertThrows(IllegalArgumentException.class, () -> GameInput.parse("Forward"));
        assertTrue(error.getMessage().contains("Unknown input 'Forward'") && error.getMessage().contains("forward, back"), error.getMessage());
        assertThrows(IllegalArgumentException.class, () -> GameInput.parse(null));
    }

    @Test void releaseAllReleasesOnlyWhatIsStillHeld() {
        List<String> events = new ArrayList<>();
        HeldInputs inputs = new HeldInputs((input, pressed) -> events.add(input.luaName() + "=" + pressed));
        inputs.set(GameInput.FORWARD, true);
        inputs.set(GameInput.JUMP, true);
        inputs.set(GameInput.FORWARD, false);
        events.clear();
        inputs.releaseAll();
        assertEquals(List.of("jump=false"), events);
        assertTrue(inputs.held().isEmpty());
        events.clear();
        inputs.releaseAll();
        assertTrue(events.isEmpty());
    }
}
