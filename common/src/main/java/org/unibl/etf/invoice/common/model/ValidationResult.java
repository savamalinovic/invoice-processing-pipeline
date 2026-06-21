package org.unibl.etf.invoice.common.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class ValidationResult implements Serializable {
    private static final long serialVersionUID = 1L;

    private boolean valid;
    private List<String> errors = new ArrayList<>();
    private String validatorTimestamp;

    public ValidationResult() {
    }

    public ValidationResult(boolean valid, List<String> errors, String validatorTimestamp) {
        this.valid = valid;
        setErrors(errors);
        this.validatorTimestamp = validatorTimestamp;
    }

    public boolean isValid() {
        return valid;
    }

    public void setValid(boolean valid) {
        this.valid = valid;
    }

    public List<String> getErrors() {
        return Collections.unmodifiableList(errors);
    }

    public void setErrors(List<String> errors) {
        this.errors = errors == null ? new ArrayList<>() : new ArrayList<>(errors);
    }

    public String getValidatorTimestamp() {
        return validatorTimestamp;
    }

    public void setValidatorTimestamp(String validatorTimestamp) {
        this.validatorTimestamp = validatorTimestamp;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ValidationResult that)) {
            return false;
        }
        return valid == that.valid
                && Objects.equals(errors, that.errors)
                && Objects.equals(validatorTimestamp, that.validatorTimestamp);
    }

    @Override
    public int hashCode() {
        return Objects.hash(valid, errors, validatorTimestamp);
    }

    @Override
    public String toString() {
        return "ValidationResult{"
                + "valid=" + valid
                + ", errors=" + errors
                + ", validatorTimestamp='" + validatorTimestamp + '\''
                + '}';
    }
}
