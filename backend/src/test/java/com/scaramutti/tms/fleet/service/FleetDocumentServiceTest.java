package com.scaramutti.tms.fleet.service;

import com.scaramutti.tms.fleet.dto.FleetUnitDocumentTypeStatus;
import com.scaramutti.tms.fleet.dto.FleetUnitDocumentsResponse;
import com.scaramutti.tms.fleet.mapper.FleetUnitServiceMapper;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.shared.exception.ApiException;
import com.scaramutti.tms.shared.repository.FleetDocumentRepository;
import com.scaramutti.tms.shared.repository.FleetDocumentRepository.FleetDocumentRow;
import com.scaramutti.tms.shared.repository.FleetUnitRepository;
import com.scaramutti.tms.shared.repository.FleetUnitRepository.FleetUnitDetailRow;
import com.scaramutti.tms.shared.repository.WorkerRepository.UserRefRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mapstruct.factory.Mappers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Los documentos de una unidad con los repositorios simulados y el mapper real: el instante lo pone el caso. */
@ExtendWith(MockitoExtension.class)
class FleetDocumentServiceTest {

    private static final LocalDate EXPIRY = LocalDate.of(2031, 3, 10);
    private static final OffsetDateTime REGISTERED_AT = OffsetDateTime.of(2030, 5, 2, 15, 0, 0, 0, ZoneOffset.UTC);
    private static final UserRefRow REGISTRAR = new UserRefRow(31, "ztestuserd01", "Rosa Chavez", "Jefe de Finanzas");

    @Mock FleetUnitRepository fleetUnitRepository;
    @Mock FleetDocumentRepository fleetDocumentRepository;
    @InjectMocks FleetDocumentService fleetDocumentService;

    @BeforeEach
    void wireRealMapper() {
        fleetDocumentService.fleetUnitServiceMapper = Mappers.getMapper(FleetUnitServiceMapper.class);
    }

    @ParameterizedTest
    @CsvSource({
        "2031-03-11T04:30:00Z, 2031-03-10, EXPIRING, 0",
        "2031-03-11T05:30:00Z, 2031-03-11, EXPIRED, -1",
    })
    void theDayIsTheOneOfLima_onBothSidesOfItsMidnight_andTheStatusTheOneOfTheCurrentDocument(String instant,
            String limaDay, String status, int days) {
        unitExists(FleetUnitKind.TRACTOR, 5);
        when(fleetDocumentRepository.listOfUnitNewestFirstByType(FleetUnitKind.TRACTOR, 5))
            .thenReturn(List.of(document(9L, "SOAT", EXPIRY), document(4L, "SOAT", EXPIRY.plusYears(1))));

        FleetUnitDocumentsResponse response =
            fleetDocumentService.listFleetUnitDocumentsAt(FleetUnitKind.TRACTOR, 5, Instant.parse(instant));

        FleetUnitDocumentTypeStatus soat = response.documents().get(0);
        assertEquals(limaDay + "|" + status + "|" + days,
            response.asOf() + "|" + soat.status() + "|" + soat.daysUntilExpiry());
    }

    /** Las filas no siguen el id: el orden lo pone la consulta, y el servicio no lo cambia. */
    @Test
    void theFirstRowOfEachType_isItsCurrentOne_andTheRestItsHistoryInTheOrderTheyCome() {
        unitExists(FleetUnitKind.ESCORT, 7);
        when(fleetDocumentRepository.listOfUnitNewestFirstByType(FleetUnitKind.ESCORT, 7)).thenReturn(List.of(
            document(14L, "CIRCULATION_CARD", LocalDate.of(2031, 1, 1)),
            document(12L, "SOAT", LocalDate.of(2030, 6, 30)),
            document(21L, "SOAT", LocalDate.of(2032, 2, 1)),
            document(3L, "SOAT", LocalDate.of(2031, 8, 1)),
            document(18L, "TINTED_WINDOWS_PERMIT", LocalDate.of(2031, 4, 4))));

        List<FleetUnitDocumentTypeStatus> documents = fleetDocumentService
            .listFleetUnitDocumentsAt(FleetUnitKind.ESCORT, 7, Instant.parse("2030-01-01T12:00:00Z")).documents();

        assertEquals("SOAT 12 [21, 3]|TECHNICAL_INSPECTION - []|CIRCULATION_CARD 14 []|TINTED_WINDOWS_PERMIT 18 []",
            String.join("|", documents.stream().map(entry -> entry.type() + " "
                + (entry.current() == null ? "-" : entry.current().id()) + " "
                + entry.history().stream().map(document -> document.id()).toList()).toList()));
        assertEquals(LocalDate.of(2030, 6, 30), documents.get(0).current().expiresOn());
    }

    @Test
    void aUnitThatDoesNotExist_isNotFound_withoutReadingDocuments() {
        when(fleetUnitRepository.findDetail(FleetUnitKind.TRAILER, 8)).thenReturn(Optional.empty());

        ApiException notFound = assertThrows(ApiException.class, () -> fleetDocumentService
            .listFleetUnitDocumentsAt(FleetUnitKind.TRAILER, 8, Instant.parse("2030-01-01T12:00:00Z")));

        assertEquals("FLT-001", notFound.code());
        verifyNoInteractions(fleetDocumentRepository);
    }

    private void unitExists(FleetUnitKind kind, int id) {
        when(fleetUnitRepository.findDetail(kind, id)).thenReturn(Optional.of(new FleetUnitDetailRow(id, "ZF1990",
            null, null, null, null, null, true, null, null, null, null, REGISTERED_AT, null, REGISTERED_AT)));
    }

    private static FleetDocumentRow document(long id, String docType, LocalDate expiresOn) {
        return new FleetDocumentRow(id, docType, expiresOn, REGISTRAR, REGISTERED_AT, null, null);
    }
}
