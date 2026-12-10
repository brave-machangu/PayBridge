-- PayBridge synthetic sample data. No real customer data.
-- Timestamps are relative to the moment this script runs.
-- Customer 4 deliberately has no transfers so Query C returns a row.

INSERT INTO customers (id, full_name, email) VALUES
(1, 'Alex Morgan', 'alex@example.test'),
(2, 'Jordan Lee', 'jordan@example.test'),
(3, 'Taylor Ndlovu', 'taylor@example.test'),
(4, 'Casey Moyo', 'casey@example.test');

INSERT INTO recipients (id, customer_id, full_name, email) VALUES
(1, 1, 'Sam Morgan', 'sam@example.test'),
(2, 1, 'Chris Morgan', 'chris@example.test'),
(3, 2, 'Amina Lee', 'amina@example.test'),
(4, 3, 'Peter Ndlovu', 'peter@example.test');

INSERT INTO transfers
(id, customer_id, recipient_id, amount, fee, total, status, created_at)
VALUES
(1,1,1,10.00,2.00,12.00,'PENDING',CURRENT_TIMESTAMP - INTERVAL '2 hours'),
(2,1,2,50.00,2.00,52.00,'PENDING',CURRENT_TIMESTAMP - INTERVAL '30 minutes'),
(3,2,3,100.00,3.00,103.00,'PAID',CURRENT_TIMESTAMP - INTERVAL '3 days'),
(4,3,4,1000.00,30.00,1030.00,'FAILED',CURRENT_TIMESTAMP - INTERVAL '10 days'),
(5,1,1,66.67,2.00,68.67,'CANCELLED',CURRENT_TIMESTAMP - INTERVAL '1 day'),
(6,2,3,200.00,6.00,206.00,'PENDING',CURRENT_TIMESTAMP - INTERVAL '90 minutes'),
(7,3,4,25.00,2.00,27.00,'PAID',CURRENT_TIMESTAMP - INTERVAL '5 days'),
(8,2,3,75.00,2.25,77.25,'PENDING',CURRENT_TIMESTAMP - INTERVAL '1 month' - INTERVAL '2 days'),
(9,1,2,500.00,15.00,515.00,'PAID',CURRENT_TIMESTAMP - INTERVAL '2 months'),
(10,3,4,20.00,2.00,22.00,'PENDING',CURRENT_TIMESTAMP - INTERVAL '3 hours');

-- Explicit IDs do not advance identity sequences; move them past the sample rows.
ALTER TABLE customers ALTER COLUMN id RESTART WITH 5;
ALTER TABLE recipients ALTER COLUMN id RESTART WITH 5;
ALTER TABLE transfers ALTER COLUMN id RESTART WITH 11;
