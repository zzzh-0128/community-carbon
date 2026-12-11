ALTER TABLE member_application
    ADD COLUMN application_type ENUM('JOIN','TRANSFER') NOT NULL DEFAULT 'JOIN',
    ADD COLUMN source_membership_id BIGINT NULL,
    ADD CONSTRAINT fk_application_source FOREIGN KEY (source_membership_id) REFERENCES membership(id),
    ADD CONSTRAINT ck_application_source CHECK (
      (application_type='JOIN' AND source_membership_id IS NULL) OR
      (application_type='TRANSFER' AND source_membership_id IS NOT NULL));
CREATE INDEX ix_claim_member_status ON carbon_claim(membership_id,status);
