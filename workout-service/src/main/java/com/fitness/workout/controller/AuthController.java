package com.fitness.workout.controller;

import com.fitness.workout.config.ApiConfig;
import com.fitness.workout.dto.LoginRequest;
import com.fitness.workout.dto.LoginResponse;
import com.fitness.workout.dto.RegisterRequest;
import com.fitness.workout.dto.UserResponse;
import com.fitness.workout.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Controller REST de autenticación.
 *
 * Sus rutas (/api/workout-service/auth/**) son públicas en SecurityConfig: para
 * registrarse o hacer login no se puede exigir estar ya autenticado.
 */
@Tag(name = "Auth", description = "Registro de usuarios y login con JWT")
@RestController
@RequestMapping(ApiConfig.API_BASE_URL + "auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    // @Valid activa las validaciones del record (@Email, @Size...). Si fallan, el
    // GlobalExceptionHandler devuelve un 400 con el detalle de cada campo.
    @Operation(summary = "Registrar un nuevo usuario")
    @ApiResponse(responseCode = "201", description = "Usuario registrado correctamente")
    @ApiResponse(responseCode = "400", description = "Datos de entrada inválidos")
    @ApiResponse(responseCode = "403", description = "Código de invitación no válido")
    @ApiResponse(responseCode = "409", description = "El email ya está registrado")
    @ApiResponse(responseCode = "429", description = "Demasiados intentos desde esta IP (cabecera Retry-After)")
    // @SecurityRequirements vacío anula el requisito global de OpenApiConfig: Swagger UI
    // muestra este endpoint sin candado, coherente con permitAll() en SecurityConfig.
    @SecurityRequirements
    @PostMapping("/register")
    public ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        UserResponse response = authService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    // 200 y no 201: el login no crea ningún recurso en la BD, solo emite un token.
    @Operation(summary = "Iniciar sesión y obtener un JWT",
            description = "Devuelve un accessToken para enviar en Authorization: Bearer <token>.")
    @ApiResponse(responseCode = "200", description = "Credenciales correctas, token emitido")
    @ApiResponse(responseCode = "400", description = "Falta el email o la contraseña")
    @ApiResponse(responseCode = "401", description = "Email o contraseña incorrectos")
    @ApiResponse(responseCode = "429", description = "Demasiados intentos desde esta IP (cabecera Retry-After)")
    @SecurityRequirements
    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }
}
