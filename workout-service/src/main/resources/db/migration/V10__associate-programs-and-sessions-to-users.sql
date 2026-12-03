-- =============================================================================
-- V10: cada programa y cada sesión pasan a tener dueño (users.id).
--
-- El dueño solo se guarda en la raíz de cada árbol; los hijos lo heredan:
--   programs.user_id         ← routines ← routine_exercises ← exercise_sets
--   workout_sessions.user_id ← logged_exercises ← logged_sets
-- =============================================================================

ALTER TABLE programs         ADD COLUMN user_id BIGINT;
ALTER TABLE workout_sessions ADD COLUMN user_id BIGINT;

-- Los datos actuales (de cuando la app era de un solo usuario) pasan a ser míos por ahora de prueba.
UPDATE programs         SET user_id = (SELECT id FROM users WHERE email = 'dani@gmail.com');
UPDATE workout_sessions SET user_id = (SELECT id FROM users WHERE email = 'dani@gmail.com');

ALTER TABLE programs         MODIFY COLUMN user_id BIGINT NOT NULL;
ALTER TABLE workout_sessions MODIFY COLUMN user_id BIGINT NOT NULL;

-- Índices por donde se va a buscar (todas las consultas filtran por dueño).
-- Se crean antes de la FK para que InnoDB los reutilice en vez de generar uno propio.
CREATE INDEX idx_programs_user_id         ON programs (user_id);
CREATE INDEX idx_workout_sessions_user_id ON workout_sessions (user_id, session_date);

ALTER TABLE programs
    ADD CONSTRAINT fk_programs_user FOREIGN KEY (user_id) REFERENCES users (id);
ALTER TABLE workout_sessions
    ADD CONSTRAINT fk_workout_sessions_user FOREIGN KEY (user_id) REFERENCES users (id);

-- Las rutinas heredan el dueño de su programa: una rutina sin programa no tendría
-- dueño, así que program_id pasa a ser obligatorio.
ALTER TABLE routines MODIFY COLUMN program_id BIGINT NOT NULL;
