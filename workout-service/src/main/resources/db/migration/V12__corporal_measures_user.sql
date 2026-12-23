-- Medidas corporales: cada fila es un registro de un usuario en un momento concreto.
CREATE TABLE measures (
    id          BIGINT          NOT NULL AUTO_INCREMENT,
    user_id     BIGINT          NOT NULL,
    weight_kg   DECIMAL(5,2),
    biceps_cm   DECIMAL(5,2),
    waist_cm    DECIMAL(5,2),
    hip_cm      DECIMAL(5,2),
    chest_cm    DECIMAL(5,2),
    neck_cm     DECIMAL(5,2),
    thigh_cm    DECIMAL(5,2),
    -- DATETIME y no TIMESTAMP: TIMESTAMP convierte el valor según la zona horaria de la sesión de MySQL.
    measured_at DATETIME(6)     NOT NULL,
    PRIMARY KEY (id),
    -- Las consultas filtran por dueño y rango de fechas. La FK reutiliza este índice (user_id va primero).
    INDEX idx_measures_user_id_measured_at (user_id, measured_at),
    CONSTRAINT fk_measures_user FOREIGN KEY (user_id) REFERENCES users (id)
);

-- La altura apenas cambia en un adulto: va en el usuario y no se repite en cada registro.
-- Nullable porque los usuarios ya registrados no la han indicado.
ALTER TABLE users ADD COLUMN height_cm DECIMAL(5,2);
