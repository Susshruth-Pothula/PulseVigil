package io.github.susshruthpothula.pulsevigil.webhook;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "webhooks")
public class Webhook {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 2048)
    private String url;

    @Column(nullable = false, length = 128, updatable = false)
    private String secret;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "reminder_minutes")
    private Integer reminderMinutes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Webhook() {
    }

    public Webhook(String name, String url, String secret, boolean enabled, Integer reminderMinutes) {
        this.name = name;
        this.url = url;
        this.secret = secret;
        this.enabled = enabled;
        this.reminderMinutes = reminderMinutes;
    }

    // Postgres keeps microseconds, so the saved value is the same one we get back later
    @PrePersist
    void onCreate() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    // the secret stays the same, it can't be changed through an update
    public void update(String name, String url, boolean enabled, Integer reminderMinutes) {
        this.name = name;
        this.url = url;
        this.enabled = enabled;
        this.reminderMinutes = reminderMinutes;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getUrl() { return url; }
    public String getSecret() { return secret; }
    public boolean isEnabled() { return enabled; }
    public Integer getReminderMinutes() { return reminderMinutes; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    // Leaves out the secret and the URL (chat webhook URLs often have a token in them),
    // in case a webhook ever ends up in a log line.
    @Override
    public String toString() {
        return "Webhook[id=" + id + ", name=" + name + ", enabled=" + enabled + "]";
    }
}
