package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.auth.security.CurrentUser;
import com.scaramutti.tms.fleet.api.FleetUnitResource;
import com.scaramutti.tms.fleet.mapper.FleetUnitServiceMapper;
import com.scaramutti.tms.fleet.service.cmd.CreateFleetUnitCommand;
import com.scaramutti.tms.fleet.service.cmd.DeactivateFleetUnitCommand;
import com.scaramutti.tms.fleet.service.cmd.UpdateFleetUnitCommand;
import com.scaramutti.tms.shared.repository.EscortVehicleRepository;
import com.scaramutti.tms.shared.repository.TractorRepository;
import com.scaramutti.tms.shared.repository.TrailerRepository;
import com.scaramutti.tms.shared.repository.ResourceStatusRepository;
import com.scaramutti.tms.shared.repository.UserRepository;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import com.scaramutti.tms.shared.repository.FleetUnitRepository;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitDetailRow;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitRow;
import com.scaramutti.tms.shared.repository.ServiceRepository;
import com.scaramutti.tms.shared.repository.ServiceRepository.FleetUnitActiveServiceRow;
import com.scaramutti.tms.shared.repository.WorkerRepository.UserRefRow;
import com.scaramutti.tms.fleet.dto.FleetUnitDetailResponse;
import com.scaramutti.tms.shared.exception.ApiException;
import com.scaramutti.tms.fleet.dto.FleetUnitResponse;
import com.scaramutti.tms.fleet.service.cmd.ListFleetUnitsQuery;
import com.scaramutti.tms.sharedcatalogs.model.FleetResourceStatus;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.model.TrailerFamily;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mapstruct.factory.Mappers;

import java.lang.reflect.Method;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** El servicio de flota con los repositorios simulados y el mapper real. */
@ExtendWith(MockitoExtension.class)
class FleetUnitServiceTest {

    @Mock FleetUnitRepository fleetUnitRepository;
    @Mock ServiceRepository serviceRepository;
    @Mock UserRepository userRepository;
    @Mock ResourceStatusRepository resourceStatusRepository;
    @Mock FleetUnitWriteLock fleetUnitWriteLock;
    @Mock CurrentUser currentUser;
    @Mock TractorRepository tractorRepository;
    @Mock TrailerRepository trailerRepository;
    @Mock EscortVehicleRepository escortVehicleRepository;
    @InjectMocks FleetUnitService fleetUnitService;

    // El mapper es un colaborador REAL (impl generada por MapStruct), no un mock:
    // estos tests cubren justamente el shaping fila a response (incluido el kind).
    @BeforeEach
    void wireRealMapper() {
        fleetUnitService.fleetUnitServiceMapper = Mappers.getMapper(FleetUnitServiceMapper.class);
    }

    @Test
    void listFleetUnits_delegatesFilterAndMapsKindToEnum() {
        when(fleetUnitRepository.search(FleetUnitKind.TRACTOR, true))
            .thenReturn(List.of(
                new FleetUnitRow("TRACTOR", 5, "ABC123", "Volvo", "FH", null, null, null, "available", true)));

        List<FleetUnitResponse> result =
            fleetUnitService.listFleetUnits(new ListFleetUnitsQuery(FleetUnitKind.TRACTOR, true, null));

        verify(fleetUnitRepository).search(FleetUnitKind.TRACTOR, true);
        assertEquals(1, result.size());
        FleetUnitResponse r = result.get(0);
        assertEquals(FleetUnitKind.TRACTOR, r.kind());
        assertEquals(5, r.id());
        assertEquals("ABC123", r.plate());
        assertEquals("Volvo", r.brand());
        assertEquals("FH", r.model());
        assertEquals(FleetResourceStatus.AVAILABLE, r.status());
        assertEquals(true, r.isActive());
    }

    @Test
    void listFleetUnits_rowWithoutBrandOrModel_mapsThemNull() {
        when(fleetUnitRepository.search(null, null))
            .thenReturn(List.of(
                new FleetUnitRow("TRAILER", 9, "XYZ789", null, null, null, null, null, "not_available", true)));

        List<FleetUnitResponse> result =
            fleetUnitService.listFleetUnits(new ListFleetUnitsQuery(null, null, null));

        FleetUnitResponse r = result.get(0);
        assertEquals(FleetUnitKind.TRAILER, r.kind());
        assertNull(r.brand());
        assertNull(r.model());
        assertEquals(FleetResourceStatus.NOT_AVAILABLE, r.status());
    }

    /** La escolta llega del repo sin estado (su rama de la union lo emite en NULL). */
    @Test
    void listFleetUnits_escortRowMapsStatusNull() {
        when(fleetUnitRepository.search(FleetUnitKind.ESCORT, null))
            .thenReturn(List.of(
                new FleetUnitRow("ESCORT", 3, "QWE456", "Toyota", "Hilux", null, null, null, null, true)));

        List<FleetUnitResponse> result =
            fleetUnitService.listFleetUnits(new ListFleetUnitsQuery(FleetUnitKind.ESCORT, null, null));

        assertNull(result.get(0).status());
    }

    /**
     * Un estado que no esta en el dominio de la API (alguien agrego una fila al catalogo de v1)
     * revienta: servir la unidad sin estado la haria pasar por "sin dato" en la asignacion.
     */
    @Test
    void listFleetUnits_statusOutsideTheApiDomain_fails() {
        when(fleetUnitRepository.search(null, null))
            .thenReturn(List.of(
                new FleetUnitRow("TRACTOR", 5, "ABC123", "Volvo", "FH", null, null, null, "en_ruta", true)));

        assertThrows(IllegalStateException.class,
            () -> fleetUnitService.listFleetUnits(new ListFleetUnitsQuery(null, null, null)));
    }

    @Test
    void listFleetUnits_trailerRowMapsItsFamilyDetailAndBrand_andTheTractorItsYear() {
        when(fleetUnitRepository.search(null, null)).thenReturn(List.of(
            new FleetUnitRow("TRAILER", 9, "XYZ789", "Randon", null, null, "PLATAFORMA_CONTAINERA", "containera 20",
                "available", true),
            new FleetUnitRow("TRACTOR", 5, "ABC123", "Volvo", "FH", 2019, null, "brazo grua", "available", true)));

        List<FleetUnitResponse> result = fleetUnitService.listFleetUnits(new ListFleetUnitsQuery(null, null, null));

        assertEquals(new FleetUnitResponse(FleetUnitKind.TRAILER, 9, "XYZ789", true, "Randon", "containera 20", null,
            null, TrailerFamily.PLATAFORMA_CONTAINERA, FleetResourceStatus.AVAILABLE, true), result.get(0));
        assertEquals(new FleetUnitResponse(FleetUnitKind.TRACTOR, 5, "ABC123", true, "Volvo", "brazo grua", "FH",
            2019, null, FleetResourceStatus.AVAILABLE, true), result.get(1));
    }

    @Test
    void listFleetUnits_aPlateWithoutDigits_isNotAnOfficialPlate() {
        when(fleetUnitRepository.search(null, null)).thenReturn(List.of(
            new FleetUnitRow("TRAILER", 9, "QWERTY", null, null, null, "MODULAR", null, "available", true)));

        assertFalse(fleetUnitService.listFleetUnits(new ListFleetUnitsQuery(null, null, null)).get(0)
            .hasOfficialPlate());
    }

    /** La busqueda filtra lo que trajo el repositorio con los filtros. */
    @Test
    void listFleetUnits_withQ_keepsTheRowsThatHaveEveryWord() {
        when(fleetUnitRepository.search(FleetUnitKind.TRAILER, true)).thenReturn(List.of(
            new FleetUnitRow("TRAILER", 1, "ZF0101", "Randon", null, null, "CAMACUNA", "c/ motor 45", "available",
                true),
            new FleetUnitRow("TRAILER", 2, "ZF0102", null, null, null, "CAMACUNA", null, "available", true),
            new FleetUnitRow("TRAILER", 3, "ZF0103", null, null, null, "CAMABAJA", "c/ motor 45", "available", true)));

        assertEquals(List.of(1), ids(new ListFleetUnitsQuery(FleetUnitKind.TRAILER, true, "camacuna motor")));
        assertEquals(List.of(1), ids(new ListFleetUnitsQuery(FleetUnitKind.TRAILER, true, "randon")));
        assertEquals(List.of(3), ids(new ListFleetUnitsQuery(FleetUnitKind.TRAILER, true, "zf-0103")));
        assertEquals(List.of(1, 2, 3), ids(new ListFleetUnitsQuery(FleetUnitKind.TRAILER, true, "--")));
        assertEquals(List.of(1, 2, 3), ids(new ListFleetUnitsQuery(FleetUnitKind.TRAILER, true, null)));
    }

    @Test
    void listFleetUnits_tractorModelAndEscortDetail_areSearched() {
        when(fleetUnitRepository.search(null, null)).thenReturn(List.of(
            new FleetUnitRow("TRACTOR", 1, "TRK001", "Volvo", "FH16", 2019, null, null, "available", true),
            new FleetUnitRow("ESCORT", 2, "ESC001", "Toyota", "Hilux", 2020, null, "con baliza", null, true)));

        assertEquals(List.of(1), ids(new ListFleetUnitsQuery(null, null, "fh16")));
        assertEquals(List.of(2), ids(new ListFleetUnitsQuery(null, null, "baliza")));
    }

    @Test
    void listFleetUnits_emptyRepositoryResult_returnsEmptyList() {
        when(fleetUnitRepository.search(FleetUnitKind.ESCORT, null)).thenReturn(List.of());

        List<FleetUnitResponse> result =
            fleetUnitService.listFleetUnits(new ListFleetUnitsQuery(FleetUnitKind.ESCORT, null, null));

        assertEquals(0, result.size());
    }

    @Test
    void getFleetUnit_mapsTheRowWithTheKindOfThePathAndItsTrips() {
        OffsetDateTime createdAt = OffsetDateTime.of(2026, 11, 1, 12, 0, 0, 0, ZoneOffset.UTC);
        OffsetDateTime deactivatedAt = createdAt.plusDays(3);
        UserRefRow creator = new UserRefRow(1, "admin", "Ada Admin", "Administrador");
        UserRefRow editor = new UserRefRow(2, "sales", "Valeria Torres", "Ejecutivo de Ventas");
        UserRefRow deactivator = new UserRefRow(3, "dispatcher", "Coord Ops", null);
        when(fleetUnitRepository.findDetail(FleetUnitKind.TRAILER, 7)).thenReturn(Optional.of(new FleetUnitDetailRow(
            7, "ZF0107", "Randon", null, null, "CAMACUNA", "c/ motor 45", false, "vendida", deactivatedAt,
            deactivator, creator, createdAt, editor, createdAt.plusDays(2))));
        when(serviceRepository.listActiveServicesOfFleetUnit(FleetUnitKind.TRAILER, 7))
            .thenReturn(List.of(new FleetUnitActiveServiceRow(11L, "SRV-0011", "IN_PROGRESS")));

        FleetUnitDetailResponse unit = fleetUnitService.getFleetUnit(FleetUnitKind.TRAILER, 7);

        assertEquals(FleetUnitKind.TRAILER, unit.kind());
        assertEquals(7, unit.id());
        assertEquals("ZF0107", unit.plate());
        assertEquals(true, unit.hasOfficialPlate());
        assertEquals(TrailerFamily.CAMACUNA, unit.trailerFamily());
        assertEquals("c/ motor 45", unit.detail());
        assertEquals("Randon", unit.brand());
        assertNull(unit.model());
        assertNull(unit.year());
        assertEquals(false, unit.isActive());
        assertEquals("vendida", unit.deactivationReason());
        assertEquals(deactivatedAt, unit.deactivatedAt());
        assertEquals("dispatcher", unit.deactivatedBy().username());
        assertNull(unit.deactivatedBy().position());
        assertEquals("admin", unit.createdBy().username());
        assertEquals(createdAt, unit.createdAt());
        assertEquals("Valeria Torres", unit.updatedBy().fullName());
        assertEquals(createdAt.plusDays(2), unit.updatedAt());
        assertEquals(1, unit.activeServices().size());
        assertEquals(11L, unit.activeServices().get(0).id());
        assertEquals("SRV-0011", unit.activeServices().get(0).code());
        assertEquals("IN_PROGRESS", unit.activeServices().get(0).status());
    }

    @Test
    void getFleetUnit_aUnitThatDoesNotExist_isFlt001_withoutLookingForTrips() {
        when(fleetUnitRepository.findDetail(FleetUnitKind.ESCORT, 9)).thenReturn(Optional.empty());

        ApiException notFound = assertThrows(ApiException.class,
            () -> fleetUnitService.getFleetUnit(FleetUnitKind.ESCORT, 9));

        assertEquals("FLT-001", notFound.code());
        assertEquals(404, notFound.status());
        verifyNoInteractions(serviceRepository);
    }

    /** Quien escribe se relee antes de escribir nada, ni de buscar el estado con que nace la unidad. */
    @Test
    void createFleetUnit_aWriterNoLongerEnabled_isCom003_beforeWritingAnything() {
        when(currentUser.requireId()).thenReturn(41);
        when(userRepository.isEnabledToWrite(41, FleetUnitService.WRITE_ROLES)).thenReturn(false);

        ApiException forbidden = assertThrows(ApiException.class, () -> fleetUnitService.createFleetUnit(
            new CreateFleetUnitCommand(FleetUnitKind.TRACTOR, "ABC123", null, null, null, null, null)));

        assertEquals("COM-003", forbidden.code());
        verifyNoInteractions(fleetUnitWriteLock, resourceStatusRepository);
    }

    @Test
    void updateFleetUnit_aUnitThatDoesNotExist_isFlt001_beforeRereadingTheWriter() {
        when(trailerRepository.count("id", 9)).thenReturn(0L);

        ApiException notFound = assertThrows(ApiException.class, () -> fleetUnitService.updateFleetUnit(
            new UpdateFleetUnitCommand(FleetUnitKind.TRAILER, 9, "ZF0701", null, null, null, null, null, "CAMACUNA")));

        assertEquals("FLT-001", notFound.code());
        verifyNoInteractions(userRepository, fleetUnitWriteLock, tractorRepository, escortVehicleRepository);
    }

    @Test
    void updateFleetUnit_aWriterNoLongerEnabled_isCom003_beforeTakingTheRow() {
        when(escortVehicleRepository.count("id", 5)).thenReturn(1L);
        when(currentUser.requireId()).thenReturn(41);
        when(userRepository.isEnabledToWrite(41, FleetUnitService.WRITE_ROLES)).thenReturn(false);

        ApiException forbidden = assertThrows(ApiException.class, () -> fleetUnitService.updateFleetUnit(
            new UpdateFleetUnitCommand(FleetUnitKind.ESCORT, 5, "ZF0702", null, null, null, null, null, null)));

        assertEquals("COM-003", forbidden.code());
        verifyNoInteractions(fleetUnitWriteLock);
    }

    @Test
    void deactivateFleetUnit_aMissingReason_isFlt004_beforeLookingForTheUnit() {
        ApiException reasonRequired = assertThrows(ApiException.class, () -> fleetUnitService.deactivateFleetUnit(
            new DeactivateFleetUnitCommand(FleetUnitKind.TRACTOR, 9, "ab")));

        assertEquals("FLT-004", reasonRequired.code());
        verifyNoInteractions(tractorRepository, userRepository, fleetUnitWriteLock);
    }

    @Test
    void deactivateFleetUnit_aUnitThatDoesNotExist_isFlt001_beforeRereadingTheWriter() {
        when(tractorRepository.count("id", 9)).thenReturn(0L);

        ApiException notFound = assertThrows(ApiException.class, () -> fleetUnitService.deactivateFleetUnit(
            new DeactivateFleetUnitCommand(FleetUnitKind.TRACTOR, 9, "Vendida")));

        assertEquals("FLT-001", notFound.code());
        verifyNoInteractions(userRepository, fleetUnitWriteLock, trailerRepository, escortVehicleRepository);
    }

    @Test
    void deactivateFleetUnit_aWriterNoLongerEnabled_isCom003_beforeTakingTheRow() {
        when(trailerRepository.count("id", 5)).thenReturn(1L);
        when(currentUser.requireId()).thenReturn(41);
        when(userRepository.isEnabledToWrite(41, FleetUnitService.WRITE_ROLES)).thenReturn(false);

        ApiException forbidden = assertThrows(ApiException.class, () -> fleetUnitService.deactivateFleetUnit(
            new DeactivateFleetUnitCommand(FleetUnitKind.TRAILER, 5, "Vendida")));

        assertEquals("COM-003", forbidden.code());
        verifyNoInteractions(fleetUnitWriteLock);
    }

    @Test
    void reactivateFleetUnit_aUnitThatDoesNotExist_isFlt001_beforeRereadingTheWriter() {
        when(escortVehicleRepository.count("id", 9)).thenReturn(0L);

        ApiException notFound = assertThrows(ApiException.class,
            () -> fleetUnitService.reactivateFleetUnit(FleetUnitKind.ESCORT, 9));

        assertEquals("FLT-001", notFound.code());
        verifyNoInteractions(userRepository, fleetUnitWriteLock, tractorRepository, trailerRepository);
    }

    @Test
    void reactivateFleetUnit_aWriterNoLongerEnabled_isCom003_beforeTakingTheRow() {
        when(tractorRepository.count("id", 5)).thenReturn(1L);
        when(currentUser.requireId()).thenReturn(41);
        when(userRepository.isEnabledToWrite(41, FleetUnitService.WRITE_ROLES)).thenReturn(false);

        ApiException forbidden = assertThrows(ApiException.class,
            () -> fleetUnitService.reactivateFleetUnit(FleetUnitKind.TRACTOR, 5));

        assertEquals("COM-003", forbidden.code());
        verifyNoInteractions(fleetUnitWriteLock);
    }

    @Test
    void theWriterIsReread_withTheRolesOfEveryWriteOfTheResource() {
        List<Method> writes = Arrays.stream(FleetUnitResource.class.getDeclaredMethods())
            .filter(method -> method.isAnnotationPresent(POST.class) || method.isAnnotationPresent(PUT.class)
                || method.isAnnotationPresent(PATCH.class) || method.isAnnotationPresent(DELETE.class))
            .toList();

        assertEquals(4, writes.size(), "una escritura nueva entra en esta cuenta");
        for (Method write : writes) {
            assertEquals(FleetUnitService.WRITE_ROLES, Set.of(write.getAnnotation(RolesAllowed.class).value()),
                write.getName());
        }
        assertEquals(Set.of("admin", "general_manager", "operations_manager", "finance_manager"),
            FleetUnitService.WRITE_ROLES);
    }

    private List<Integer> ids(ListFleetUnitsQuery query) {
        return fleetUnitService.listFleetUnits(query).stream().map(FleetUnitResponse::id).toList();
    }
}
