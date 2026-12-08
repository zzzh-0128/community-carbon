CREATE TABLE community_application (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    applicant_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    description VARCHAR(1000) NOT NULL,
    contact VARCHAR(160) NOT NULL,
    status ENUM('PENDING','APPROVED','REJECTED') NOT NULL DEFAULT 'PENDING',
    pending_applicant BIGINT GENERATED ALWAYS AS (IF(status='PENDING', applicant_id, NULL)) STORED UNIQUE,
    reason VARCHAR(500),
    reviewer_id BIGINT,
    submitted_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_at TIMESTAMP NULL,
    FOREIGN KEY (applicant_id) REFERENCES carbon_account(id),
    FOREIGN KEY (reviewer_id) REFERENCES carbon_account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    application_id BIGINT NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL UNIQUE,
    description VARCHAR(1000) NOT NULL,
    contact VARCHAR(160) NOT NULL,
    owner_id BIGINT NOT NULL,
    FOREIGN KEY (application_id) REFERENCES community_application(id),
    FOREIGN KEY (owner_id) REFERENCES carbon_account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE community_admin (
    community_id BIGINT NOT NULL,
    account_id BIGINT NOT NULL,
    PRIMARY KEY (community_id,account_id),
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (account_id) REFERENCES carbon_account(id)
) ENGINE=InnoDB;

CREATE TABLE membership (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id BIGINT NOT NULL,
    community_id BIGINT NOT NULL,
    joined_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ended_at TIMESTAMP NULL,
    active_account BIGINT GENERATED ALWAYS AS (IF(ended_at IS NULL, account_id, NULL)) STORED UNIQUE,
    FOREIGN KEY (account_id) REFERENCES carbon_account(id),
    FOREIGN KEY (community_id) REFERENCES community(id)
) ENGINE=InnoDB;

CREATE TABLE resident_affiliation (
    account_id BIGINT PRIMARY KEY,
    membership_id BIGINT UNIQUE,
    FOREIGN KEY (account_id) REFERENCES carbon_account(id),
    FOREIGN KEY (membership_id) REFERENCES membership(id)
) ENGINE=InnoDB;
INSERT INTO resident_affiliation(account_id) SELECT id FROM carbon_account;

CREATE TABLE membership_ledger (
    membership_id BIGINT PRIMARY KEY,
    balance BIGINT NOT NULL DEFAULT 0 CHECK (balance >= 0),
    FOREIGN KEY (membership_id) REFERENCES membership(id)
) ENGINE=InnoDB;

CREATE TABLE member_application (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id BIGINT NOT NULL,
    community_id BIGINT NOT NULL,
    status ENUM('PENDING','APPROVED','REJECTED','WITHDRAWN') NOT NULL DEFAULT 'PENDING',
    pending_account BIGINT GENERATED ALWAYS AS (IF(status='PENDING', account_id, NULL)) STORED UNIQUE,
    reason VARCHAR(500),
    reviewer_id BIGINT,
    submitted_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    decided_at TIMESTAMP NULL,
    FOREIGN KEY (account_id) REFERENCES carbon_account(id),
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (reviewer_id) REFERENCES carbon_account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
