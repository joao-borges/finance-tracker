package ca.joaoborges.finance.discovery;

import ca.joaoborges.finance.merchant.Merchant;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * The remembered answer for one statement descriptor, so the same text is never
 * looked up twice. {@code merchant} is set only when {@code outcome} is
 * {@link LookupOutcome#IDENTIFIED}.
 */
@Entity
@Table(name = "merchant_lookups")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MerchantLookup {

    public static final int MAX_REASON_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Normalized statement text, see {@link StatementDescriptor#key()}. */
    @Column(name = "descriptor_key", nullable = false, unique = true)
    private String descriptorKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private LookupOutcome outcome;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "merchant_id")
    private Merchant merchant;

    private String reason;

    @Column(name = "looked_up_at", nullable = false)
    private Instant lookedUpAt;

}
