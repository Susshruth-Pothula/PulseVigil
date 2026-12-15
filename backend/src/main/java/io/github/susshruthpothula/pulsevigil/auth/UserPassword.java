package io.github.susshruthpothula.pulsevigil.auth;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = UserPassword.Validator.class)
public @interface UserPassword {

    String message() default "is not a valid password";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<UserPassword, String> {

        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            String problem = problem(value);
            if (problem == null) {
                return true;
            }
            context.disableDefaultConstraintViolation();
            context.buildConstraintViolationWithTemplate(problem).addConstraintViolation();
            return false;
        }

        static String problem(String value) {
            if (value == null) {
                return "must not be empty";
            }
            if (value.length() < InitialUserCreator.MIN_PASSWORD_LENGTH) {
                return "must be at least " + InitialUserCreator.MIN_PASSWORD_LENGTH + " characters";
            }
            if (value.getBytes(StandardCharsets.UTF_8).length > AuthService.MAX_PASSWORD_BYTES) {
                return "must be at most " + AuthService.MAX_PASSWORD_BYTES + " bytes";
            }
            return null;
        }
    }
}
