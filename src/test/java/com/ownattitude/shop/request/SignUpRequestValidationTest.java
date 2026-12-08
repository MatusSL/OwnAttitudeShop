package com.ownattitude.shop.request;

import com.ownattitude.shop.validation.MaxBytes;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Annotation;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SignUpRequestValidationTest {
    private static final Validator validator =
        Validation.buildDefaultValidatorFactory().getValidator();

    private static List<Class<? extends Annotation>> violationsFor(String password) {
        SignUpRequest request = new SignUpRequest();
        request.setPassword(password);

        return validator.validateProperty(request, "password").stream()
            .map(ConstraintViolation::getConstraintDescriptor)
            .<Class<? extends Annotation>>map(descriptor ->
                descriptor.getAnnotation().annotationType())
            .toList();
    }


    @Test
    void nullIsInvalid() {
        String password = null;
        assertThat(violationsFor(password)).contains(NotBlank.class);
    }

    @Test
    void emptyPasswordIsInvalid() {
        assertThat(violationsFor("")).containsAll(List.of(Size.class, NotBlank.class, Pattern.class));
    }

    @Test
    void below12CharsIsInvalid() {
        String password = "123456789Aa";
        assertThat(violationsFor(password)).contains(Size.class);
    }

    @Test
    void missingUpperCaseIsInvalid() {
        String password = "abcdeabcde12";
        assertThat(violationsFor(password)).contains(Pattern.class);
    }

    @Test
    void missingLowerCaseIsInvalid() {
        String password = "ABCDEABCDE12";
        assertThat(violationsFor(password)).contains(Pattern.class);
    }

    @Test
    void missingNumberIsInvalid() {
        String password = "abcdeABCDEab";
        assertThat(violationsFor(password)).contains(Pattern.class);
    }

    @Test
    void above72BytesIsInvalid() {
        String password = "aA".repeat(35) + "123";
        assertThat(violationsFor(password)).contains(MaxBytes.class);
    }

    @Test
    void slovakLettersCountAsCase() {
        String password = "žŽ".repeat(12) + "12";
        assertThat(violationsFor(password)).isEmpty();
    }

    @Test
    void multiByteAt72BytesPasses() {
        String password = "A1" + "ž".repeat(35);
        assertThat(violationsFor(password)).isEmpty();
    }

    @Test
    void multibyteOver72BytesIsInvalid() {
        String password = "A1" + "ž".repeat(35) + "x";
        assertThat(violationsFor(password)).contains(MaxBytes.class);
    }

    @Test
    void validPasswordPasses() {
        assertThat(violationsFor("Abcdefgh1234")).isEmpty();
    }
}
