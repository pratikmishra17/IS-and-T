-- PostgreSQL does not index foreign key columns on its own. Without an index, looking up a
-- parent's rows (a student's shifts, a task's stock history) and deleting a parent (removing a
-- student, which must clear or delete their rows) scan the whole child table. One index per
-- foreign key column that no existing index or unique constraint already starts with.

CREATE INDEX IF NOT EXISTS idx_admins_created_by_id ON admins (created_by_id);
CREATE INDEX IF NOT EXISTS idx_students_created_by_id ON students (created_by_id);

CREATE INDEX IF NOT EXISTS idx_availability_blocks_semester_id ON availability_blocks (semester_id);
CREATE INDEX IF NOT EXISTS idx_kept_days_semester_id ON kept_days (semester_id);
CREATE INDEX IF NOT EXISTS idx_schedule_requests_student_id ON schedule_requests (student_id);
CREATE INDEX IF NOT EXISTS idx_schedule_requests_semester_id ON schedule_requests (semester_id);
CREATE INDEX IF NOT EXISTS idx_schedule_requests_reviewed_by_id ON schedule_requests (reviewed_by_id);
CREATE INDEX IF NOT EXISTS idx_shift_patterns_student_id ON shift_patterns (student_id);
CREATE INDEX IF NOT EXISTS idx_shift_exceptions_student_id ON shift_exceptions (student_id);
CREATE INDEX IF NOT EXISTS idx_shift_exceptions_created_by_id ON shift_exceptions (created_by_id);
CREATE INDEX IF NOT EXISTS idx_shift_change_requests_student_id ON shift_change_requests (student_id);
CREATE INDEX IF NOT EXISTS idx_shift_change_requests_semester_id ON shift_change_requests (semester_id);
CREATE INDEX IF NOT EXISTS idx_shift_change_requests_reviewed_by_id ON shift_change_requests (reviewed_by_id);
CREATE INDEX IF NOT EXISTS idx_time_off_requests_student_id ON time_off_requests (student_id);
CREATE INDEX IF NOT EXISTS idx_time_off_requests_reviewed_by_id ON time_off_requests (reviewed_by_id);

CREATE INDEX IF NOT EXISTS idx_tasks_created_by_id ON tasks (created_by_id);
CREATE INDEX IF NOT EXISTS idx_tasks_parent_task_id ON tasks (parent_task_id);
CREATE INDEX IF NOT EXISTS idx_task_items_item_id ON task_items (item_id);
CREATE INDEX IF NOT EXISTS idx_task_items_location_id ON task_items (location_id);
CREATE INDEX IF NOT EXISTS idx_task_offers_student_id ON task_offers (student_id);
CREATE INDEX IF NOT EXISTS idx_task_offers_reviewed_by_id ON task_offers (reviewed_by_id);
CREATE INDEX IF NOT EXISTS idx_task_pending_returns_task_id ON task_pending_returns (task_id);

CREATE INDEX IF NOT EXISTS idx_stock_levels_location_id ON stock_levels (location_id);
CREATE INDEX IF NOT EXISTS idx_inventory_transactions_location_id ON inventory_transactions (location_id);
CREATE INDEX IF NOT EXISTS idx_inventory_transactions_admin_id ON inventory_transactions (admin_id);
CREATE INDEX IF NOT EXISTS idx_inventory_transactions_student_id ON inventory_transactions (student_id);
CREATE INDEX IF NOT EXISTS idx_inventory_transactions_task_id ON inventory_transactions (task_id);
