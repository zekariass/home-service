-- The provider app's answers to job offers (Plan P1.C1, part C1b-2a; contracts/openapi/modules/
-- assignment.yaml, OFFLINE AND RETRIES): a provider action may carry `recordedAt`, the device's time
-- of the tap, which is kept as a claim and shown to staff (AdminProviderResponse `deviceRecordedAt`).
-- Every window uses the server's clock, so nothing is decided on this column.
ALTER TABLE assignments ADD COLUMN response_device_recorded_at timestamptz;
