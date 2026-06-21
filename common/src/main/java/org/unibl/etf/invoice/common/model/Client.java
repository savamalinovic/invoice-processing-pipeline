package org.unibl.etf.invoice.common.model;

import java.io.Serializable;
import java.util.Objects;

public class Client implements Serializable {
    private static final long serialVersionUID = 1L;

    private String name;
    private String jib;
    private String email;

    public Client() {
    }

    public Client(String name, String jib, String email) {
        this.name = name;
        this.jib = jib;
        this.email = email;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getJib() {
        return jib;
    }

    public void setJib(String jib) {
        this.jib = jib;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Client client)) {
            return false;
        }
        return Objects.equals(name, client.name)
                && Objects.equals(jib, client.jib)
                && Objects.equals(email, client.email);
    }

    @Override
    public int hashCode() {
        return Objects.hash(name, jib, email);
    }

    @Override
    public String toString() {
        return "Client{"
                + "name='" + name + '\''
                + ", jib='" + jib + '\''
                + ", email='" + email + '\''
                + '}';
    }
}
