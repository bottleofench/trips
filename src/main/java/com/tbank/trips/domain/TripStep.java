package com.tbank.trips.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "trip_steps")
@Getter
@Setter
@NoArgsConstructor
public class TripStep {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "order_id") private TripOrder order;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private StepType type;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private StepStatus status = StepStatus.PENDING;
    private String bookingId;
    private int attempt;   // для HOTEL: 0 = основной, 1 = :hotel-alt
    private int seq;

    public TripStep(TripOrder order, StepType type, int seq) {
        this.order = order; this.type = type; this.seq = seq;
    }
}