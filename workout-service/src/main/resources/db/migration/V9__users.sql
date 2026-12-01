-- Tabla de usuarios para la autenticación con Spring Security.
CREATE TABLE users (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    email           VARCHAR(255)    NOT NULL,
    -- Nunca se guarda la contraseña en claro, solo su hash ({bcrypt}... ~68 caracteres).
    -- 255 deja margen para migrar a otro algoritmo con DelegatingPasswordEncoder
    -- (un hash {argon2}... ocupa ~105 caracteres).
    password_hash   VARCHAR(255)    NOT NULL,
    display_name    VARCHAR(255)    NOT NULL,
    -- Se guarda el nombre del enum Role (USER/ADMIN) como texto (EnumType.STRING).
    role            VARCHAR(50)     NOT NULL,
    created_at      DATETIME(6)     NOT NULL,
    PRIMARY KEY (id),
    -- Constraint con nombre explícito para no depender del nombre autogenerado
    -- (evita tener que renombrarlo después, como pasó en V3).
    CONSTRAINT uk_users_email UNIQUE (email)
);
