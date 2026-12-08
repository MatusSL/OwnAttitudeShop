package com.ownattitude.shop.request;

import com.ownattitude.shop.validation.MaxBytes;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class SignUpRequest {
    @NotBlank
    String name;

    @Email
    @NotBlank
    String email;

    @NotBlank
    @Size(min = 12)
    @MaxBytes(value = 72)
    @Pattern(
        regexp = "(?=.*\\p{Ll})(?=.*\\p{Lu})(?=.*\\d).*",
        message = "Password must contain an uppercase letter, a lowercase letter and a digit"
    )
    String password;
}
