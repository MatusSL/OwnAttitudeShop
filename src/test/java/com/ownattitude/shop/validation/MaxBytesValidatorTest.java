package com.ownattitude.shop.validation;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MaxBytesValidatorTest {
    static class Holder {
        @MaxBytes(72)
        String value;
    }

    private MaxBytesValidator validator;

    @BeforeEach
    void setUp() throws NoSuchFieldException {
        MaxBytes annotation = Holder.class
            .getDeclaredField("value")
            .getAnnotation(MaxBytes.class);

        validator = new MaxBytesValidator();
        validator.initialize(annotation);
    }

    @Test
    void nullIsValid() {
        assertThat(validator.isValid(null, null)).isTrue();
    }

    @Test
    void exactly72AsciiBytesIsValid() {
        assertThat(validator.isValid("a".repeat(72), null)).isTrue();
    }

    @Test
    void over72AsciiBytesIsInvalid() {
        String input = "a".repeat(73);
        assertThat(validator.isValid(input, null)).isFalse();
    }

    @Test
    void multibyteCountsBytesNotChars() {
        String input = "ž".repeat(36);
        assertThat(validator.isValid(input, null)).isTrue();

    }

    @Test
    void multibyteOverLimitIsInvalid() {
        String input = "ž".repeat(36) + "a";
        assertThat(validator.isValid(input, null)).isFalse();

    }

    @Test
    void emojiCountsFourBytes() {
        String input = "\uD83D\uDE00".repeat(18);
        assertThat(validator.isValid(input, null)).isTrue();

    }

    @Test
    void emojiOverLimitIsInvalid() {
        String input = "\uD83D\uDE00".repeat(19);
        assertThat(validator.isValid(input, null)).isFalse();
    }

    @Test
    void exactCountOfEmojisPlusOneAsciiIsInvalid() {
        String input = "\uD83D\uDE00".repeat(18) + "a";
        assertThat(validator.isValid(input, null)).isFalse();
    }
}
