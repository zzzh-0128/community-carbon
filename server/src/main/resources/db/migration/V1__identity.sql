CREATE TABLE carbon_account (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    display_name VARCHAR(64) NOT NULL,
    role VARCHAR(24) NOT NULL DEFAULT 'RESIDENT',
    PRIMARY KEY (id),
    UNIQUE KEY uk_carbon_account_username (username),
    CONSTRAINT chk_carbon_account_role CHECK (role IN ('RESIDENT', 'PLATFORM_ADMIN'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_as_ci;
