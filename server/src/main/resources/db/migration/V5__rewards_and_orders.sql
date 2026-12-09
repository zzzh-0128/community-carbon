CREATE TABLE reward (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    community_id BIGINT NOT NULL,
    name VARCHAR(120) NOT NULL,
    description VARCHAR(2000) NOT NULL,
    points BIGINT NOT NULL CHECK (points > 0),
    stock BIGINT NOT NULL CHECK (stock >= 0),
    on_shelf BOOLEAN NOT NULL DEFAULT FALSE,
    instructions VARCHAR(2000) NOT NULL,
    image_type VARCHAR(30),
    image_content MEDIUMBLOB,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    KEY ix_reward_community (community_id,id),
    FOREIGN KEY (community_id) REFERENCES community(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE reward_order (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    account_id BIGINT NOT NULL,
    membership_id BIGINT NOT NULL,
    community_id BIGINT NOT NULL,
    reward_id BIGINT NOT NULL,
    request_id VARCHAR(80) NOT NULL,
    reward_name VARCHAR(120) NOT NULL,
    points BIGINT NOT NULL CHECK (points > 0),
    instructions VARCHAR(2000) NOT NULL,
    status ENUM('PENDING','READY','COMPLETED','REJECTED','CANCELLED') NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_order_request (account_id,request_id),
    KEY ix_order_community (community_id,id),
    KEY ix_order_member_status (membership_id,status),
    FOREIGN KEY (account_id) REFERENCES carbon_account(id),
    FOREIGN KEY (membership_id) REFERENCES membership(id),
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (reward_id) REFERENCES reward(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE reward_order_history (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_id BIGINT NOT NULL,
    community_id BIGINT NOT NULL,
    from_status VARCHAR(20),
    to_status VARCHAR(20) NOT NULL,
    operator_id BIGINT NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_order_transition (order_id,to_status),
    FOREIGN KEY (order_id) REFERENCES reward_order(id),
    FOREIGN KEY (community_id) REFERENCES community(id),
    FOREIGN KEY (operator_id) REFERENCES carbon_account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
