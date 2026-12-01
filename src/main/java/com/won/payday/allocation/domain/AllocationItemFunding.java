package com.won.payday.allocation.domain;

import com.won.payday.global.domain.CreatedTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.ColumnDefault;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "allocation_item_funding")
@Check(name = "ck_allocation_item_funding_erd_v21", constraints =
    "(num_nonnulls(reservation_id, source_item_id) = 1)" + " AND " +
    "(source_item_id <> item_id)" + " AND " +
    "(amount > 0)" + " AND " +
    "(consumed_amount >= 0 AND released_amount >= 0 AND consumed_amount + released_amount <= amount)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AllocationItemFunding extends CreatedTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "reservation_id", nullable = true)
    private Long reservationId;

    @Column(name = "source_item_id", nullable = true)
    private Long sourceItemId;

    @Column(name = "amount", nullable = false)
    private Long amount;

    @ColumnDefault("0")
    @Column(name = "consumed_amount", nullable = false)
    private Long consumedAmount = 0L;

    @ColumnDefault("0")
    @Column(name = "released_amount", nullable = false)
    private Long releasedAmount = 0L;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "item_id", nullable = false, insertable = false, updatable = false)
    private AllocationItem itemRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "reservation_id", nullable = true, insertable = false, updatable = false)
    private FundReservation reservationRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "source_item_id", nullable = true, insertable = false, updatable = false)
    private AllocationItem sourceItemRef;
}
