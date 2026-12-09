CREATE TABLE activity_rule_version (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    community_id BIGINT NOT NULL,
    previous_id BIGINT UNIQUE,
    version_no INT NOT NULL,
    category VARCHAR(80) NOT NULL,
    unit VARCHAR(24) NOT NULL,
    coefficient DECIMAL(10,6) NOT NULL CHECK (coefficient > 0),
    basis VARCHAR(1000) NOT NULL,
    base_points INT NOT NULL CHECK (base_points >= 0),
    points_per_kg DECIMAL(7,3) NOT NULL CHECK (points_per_kg >= 0),
    daily_limit INT NOT NULL CHECK (daily_limit >= 0),
    monthly_limit INT NOT NULL CHECK (monthly_limit >= 0),
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (previous_id) REFERENCES activity_rule_version(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE activity (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    community_id BIGINT NOT NULL,
    rule_version_id BIGINT NOT NULL,
    title VARCHAR(120) NOT NULL,
    description VARCHAR(2000) NOT NULL,
    starts_at DATETIME NOT NULL,
    ends_at DATETIME NOT NULL,
    signup_deadline DATETIME NOT NULL,
    proof_requirement VARCHAR(500) NOT NULL,
    status ENUM('PUBLISHED','CANCELLED') NOT NULL DEFAULT 'PUBLISHED',
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (rule_version_id) REFERENCES activity_rule_version(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE activity_enrollment (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    activity_id BIGINT NOT NULL,
    community_id BIGINT NOT NULL,
    membership_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    status ENUM('ACTIVE','CANCELLED') NOT NULL DEFAULT 'ACTIVE',
    enrolled_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_enrollment(activity_id,membership_id),
    FOREIGN KEY (activity_id) REFERENCES activity(id),
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (membership_id) REFERENCES membership(id),
    FOREIGN KEY (account_id) REFERENCES carbon_account(id)
) ENGINE=InnoDB;

CREATE TABLE carbon_claim (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    enrollment_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    community_id BIGINT NOT NULL,
    membership_id BIGINT NOT NULL,
    rule_version_id BIGINT NOT NULL,
    category VARCHAR(80) NOT NULL,
    unit VARCHAR(24) NOT NULL,
    quantity DECIMAL(12,3) NOT NULL CHECK (quantity > 0),
    behavior_date DATE NOT NULL,
    coefficient DECIMAL(10,6) NOT NULL,
    basis VARCHAR(1000) NOT NULL,
    base_points INT NOT NULL,
    points_per_kg DECIMAL(7,3) NOT NULL,
    daily_limit INT NOT NULL,
    monthly_limit INT NOT NULL,
    status ENUM('PENDING','APPROVED','REJECTED','WITHDRAWN') NOT NULL DEFAULT 'PENDING',
    active_enrollment BIGINT GENERATED ALWAYS AS (IF(status IN ('PENDING','APPROVED'),enrollment_id,NULL)) STORED UNIQUE,
    reason VARCHAR(500),
    submitted_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (enrollment_id) REFERENCES activity_enrollment(id),
    FOREIGN KEY (account_id) REFERENCES carbon_account(id),
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (membership_id) REFERENCES membership(id),
    FOREIGN KEY (rule_version_id) REFERENCES activity_rule_version(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE claim_proof (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    claim_id BIGINT NOT NULL UNIQUE,
    community_id BIGINT NOT NULL,
    media_type VARCHAR(20) NOT NULL,
    content MEDIUMBLOB NOT NULL,
    FOREIGN KEY (claim_id) REFERENCES carbon_claim(id),
    FOREIGN KEY (community_id) REFERENCES community(id)
) ENGINE=InnoDB;

CREATE TABLE resident_notice (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id BIGINT NOT NULL,
    community_id BIGINT NOT NULL,
    activity_id BIGINT NOT NULL,
    message VARCHAR(500) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (account_id) REFERENCES carbon_account(id),
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (activity_id) REFERENCES activity(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
