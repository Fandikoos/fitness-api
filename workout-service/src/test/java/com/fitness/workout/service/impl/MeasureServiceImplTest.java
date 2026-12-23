package com.fitness.workout.service.impl;

import com.fitness.workout.dto.MeasureRequest;
import com.fitness.workout.dto.MeasureResponse;
import com.fitness.workout.entity.MeasureEntity;
import com.fitness.workout.entity.UserEntity;
import com.fitness.workout.exception.BusinessValidationException;
import com.fitness.workout.exception.EntityNotFoundException;
import com.fitness.workout.mapper.MeasureMapper;
import com.fitness.workout.repository.MeasureRepository;
import com.fitness.workout.repository.UserRepository;
import com.fitness.workout.security.CurrentUser;
import com.fitness.workout.validation.MeasureValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Tests unitarios de MeasureServiceImpl, sin Spring: dependencias mockeadas y reloj fijo.
 */
@ExtendWith(MockitoExtension.class)
class MeasureServiceImplTest {

    private static final Long USER_ID = 1L;
    private static final LocalDateTime ORIGINAL_DATE = LocalDateTime.of(2026, 12, 1, 8, 0);

    @Mock
    private MeasureRepository measureRepository;

    @Mock
    private MeasureMapper measureMapper;

    @Mock
    private MeasureValidator measureValidator;

    @Mock
    private UserRepository userRepository;

    @Mock
    private CurrentUser currentUser;

    private MeasureServiceImpl measureService;

    // Se construye a mano y no con @InjectMocks: Clock y ZoneId son valores reales, no mocks.
    @BeforeEach
    void setUp() {
        // 23:30:15 UTC del día 9 = 00:30:15 del día 10 en España
        Clock clock = Clock.fixed(Instant.parse("2026-12-09T23:30:15.123456Z"), ZoneOffset.UTC);
        measureService = new MeasureServiceImpl(measureRepository, measureMapper, measureValidator,
                userRepository, currentUser, clock, ZoneId.of("Europe/Madrid"));
        // lenient: el test de create con request inválido falla antes de pedir el usuario.
        lenient().when(currentUser.idUser()).thenReturn(USER_ID);
    }

    // --- create ---

    @Test
    void should_saveWithOwnerAndSpanishTime_when_dateIsMissing() {
        MeasureRequest request = buildRequest(null);
        MeasureEntity entity = MeasureEntity.builder().build();
        UserEntity owner = UserEntity.builder().id(USER_ID).build();
        MeasureResponse expected = buildResponse();
        when(measureMapper.toEntity(request)).thenReturn(entity);
        when(userRepository.getReferenceById(USER_ID)).thenReturn(owner);
        when(measureRepository.save(entity)).thenReturn(entity);
        when(measureMapper.toResponse(entity)).thenReturn(expected);

        assertThat(measureService.create(request)).isEqualTo(expected);

        assertThat(entity.getUser()).isSameAs(owner);
        assertThat(entity.getMeasuredAt()).isEqualTo(LocalDateTime.of(2026, 12, 10, 0, 30, 15));
    }

    @Test
    void should_keepRequestDate_when_dateIsInformed() {
        MeasureRequest request = buildRequest(ORIGINAL_DATE);
        MeasureEntity entity = MeasureEntity.builder().measuredAt(ORIGINAL_DATE).build();
        when(measureMapper.toEntity(request)).thenReturn(entity);
        when(measureRepository.save(entity)).thenReturn(entity);

        measureService.create(request);

        assertThat(entity.getMeasuredAt()).isEqualTo(ORIGINAL_DATE);
    }

    @Test
    void should_notSave_when_createHasNoMeasures() {
        MeasureRequest request = buildRequest(null);
        doThrow(new BusinessValidationException("vacío")).when(measureValidator).validateRequest(request);

        assertThatThrownBy(() -> measureService.create(request)).isInstanceOf(BusinessValidationException.class);

        verify(measureRepository, never()).save(any());
    }

    // --- getByDateRange ---

    @Test
    void should_includeWholeLastDay_when_searchingByRange() {
        List<MeasureEntity> entities = List.of(MeasureEntity.builder().id(1L).build());
        List<MeasureResponse> expected = List.of(buildResponse());
        when(measureRepository.findByUserIdInRange(USER_ID,
                LocalDateTime.of(2026, 12, 1, 0, 0), LocalDateTime.of(2027, 1, 1, 0, 0))).thenReturn(entities);
        when(measureMapper.toResponseList(entities)).thenReturn(expected);

        assertThat(measureService.getByDateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)))
                .isEqualTo(expected);
    }

    // --- update ---

    @Test
    void should_updateMeasure_when_itBelongsToUser() {
        MeasureRequest request = buildRequest(null);
        MeasureEntity entity = MeasureEntity.builder().id(5L).build();
        MeasureResponse expected = buildResponse();
        when(measureRepository.findByIdAndUserId(5L, USER_ID)).thenReturn(Optional.of(entity));
        when(measureMapper.toResponse(entity)).thenReturn(expected);

        assertThat(measureService.update(5L, request)).isEqualTo(expected);

        verify(measureMapper).updateEntity(request, entity);
    }

    @Test
    void should_throwNotFoundBeforeValidating_when_updatingMissingOrForeignMeasure() {
        when(measureRepository.findByIdAndUserId(5L, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> measureService.update(5L, buildRequest(null)))
                .isInstanceOf(EntityNotFoundException.class);

        verifyNoInteractions(measureValidator, measureMapper);
    }

    @Test
    void should_notModifyEntity_when_updateHasNoMeasures() {
        MeasureRequest request = buildRequest(null);
        when(measureRepository.findByIdAndUserId(5L, USER_ID))
                .thenReturn(Optional.of(MeasureEntity.builder().id(5L).build()));
        doThrow(new BusinessValidationException("vacío")).when(measureValidator).validateRequest(request);

        assertThatThrownBy(() -> measureService.update(5L, request)).isInstanceOf(BusinessValidationException.class);

        verify(measureMapper, never()).updateEntity(any(), any());
    }

    // --- delete ---

    @Test
    void should_deleteMeasure_when_itBelongsToUser() {
        MeasureEntity entity = MeasureEntity.builder().id(5L).build();
        when(measureRepository.findByIdAndUserId(5L, USER_ID)).thenReturn(Optional.of(entity));

        measureService.delete(5L);

        verify(measureRepository).delete(entity);
    }

    @Test
    void should_throwNotFound_when_deletingMissingOrForeignMeasure() {
        when(measureRepository.findByIdAndUserId(5L, USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> measureService.delete(5L)).isInstanceOf(EntityNotFoundException.class);

        verify(measureRepository, never()).delete(any());
    }

    private static MeasureRequest buildRequest(LocalDateTime measuredAt) {
        return new MeasureRequest(new BigDecimal("75"), null, null, null, null, null, null, measuredAt);
    }

    private static MeasureResponse buildResponse() {
        return new MeasureResponse(5L, new BigDecimal("75"), null, null, null, null, null, null, ORIGINAL_DATE);
    }
}
