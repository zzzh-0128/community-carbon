ALTER TABLE carbon_claim
    ADD COLUMN carbon_kg DECIMAL(24,9),
    ADD COLUMN theoretical_points BIGINT,
    ADD COLUMN awarded_points BIGINT,
    ADD COLUMN reviewer_id BIGINT,
    ADD COLUMN decided_at TIMESTAMP NULL,
    ADD CONSTRAINT fk_claim_reviewer FOREIGN KEY (reviewer_id) REFERENCES carbon_account(id);

-- Limits follow the resident in a community, including later membership periods.
CREATE TABLE point_quota (
    account_id BIGINT NOT NULL,
    community_id BIGINT NOT NULL,
    category VARCHAR(80) NOT NULL,
    period_kind ENUM('DAY','MONTH') NOT NULL,
    period_start DATE NOT NULL,
    allocated BIGINT NOT NULL DEFAULT 0 CHECK (allocated >= 0),
    PRIMARY KEY (account_id,community_id,category,period_kind,period_start),
    FOREIGN KEY (account_id) REFERENCES carbon_account(id),
    FOREIGN KEY (community_id) REFERENCES community(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE points_ledger (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id BIGINT NOT NULL,
    membership_id BIGINT NOT NULL,
    community_id BIGINT NOT NULL,
    source_type VARCHAR(40) NOT NULL,
    source_id BIGINT,
    request_id VARCHAR(80),
    delta BIGINT NOT NULL,
    balance_after BIGINT NOT NULL CHECK (balance_after >= 0),
    carbon_kg DECIMAL(24,9) NOT NULL DEFAULT 0 CHECK (carbon_kg >= 0),
    theoretical_points BIGINT NOT NULL DEFAULT 0 CHECK (theoretical_points >= 0),
    reason VARCHAR(500) NOT NULL,
    operator_id BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_points_source (source_type,source_id),
    UNIQUE KEY uk_points_request (community_id,request_id),
    KEY ix_points_member (membership_id,id),
    FOREIGN KEY (account_id) REFERENCES carbon_account(id),
    FOREIGN KEY (membership_id) REFERENCES membership(id),
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (operator_id) REFERENCES carbon_account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
