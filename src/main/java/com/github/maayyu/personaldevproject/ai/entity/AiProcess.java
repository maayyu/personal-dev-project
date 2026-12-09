package com.github.maayyu.personaldevproject.ai.entity;

import java.time.Instant;

import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;

import com.github.maayyu.personaldevproject.ai.dto.ProposedResult;
import com.github.maayyu.personaldevproject.memo.entity.Memo;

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
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

@Entity
@Table(name = "ai_processes")
public class AiProcess {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "ai_processes_id_generator")
    @SequenceGenerator(name = "ai_processes_id_generator", sequenceName = "ai_processes_id_seq", allocationSize = 1)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "memo_id", nullable = true)
    private Memo memo;

    @Enumerated(EnumType.STRING)
    @Column(name = "process_type", nullable = false, length = 20)
    private AiProcessType processType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AiProcessStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "proposed_result", nullable = true)
    private ProposedResult proposedResult;

    @Column(name = "proposed_at", nullable = true)
    private Instant proposedAt;

    @Column(name = "error_message", nullable = true, length = 500)
    private String errorMessage;

    @Generated(event = EventType.INSERT)
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "started_at", nullable = true)
    private Instant startedAt;

    @Column(name = "completed_at", nullable = true)
    private Instant completedAt;

    @Generated(event = EventType.INSERT)
    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    protected AiProcess() {
    }

    public AiProcess(Memo memo, AiProcessType processType) {
        this.memo = memo;
        this.processType = processType;
        this.status = AiProcessStatus.PROCESSING;
    }

    public Long getId() {
        return id;
    }

    public Memo getMemo() {
        return memo;
    }

    public AiProcessType getProcessType() {
        return processType;
    }

    public AiProcessStatus getStatus() {
        return status;
    }

    public ProposedResult getProposedResult() {
        return proposedResult;
    }

    public Instant getProposedAt() {
        return proposedAt;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

}
