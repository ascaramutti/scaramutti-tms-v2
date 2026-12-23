package com.scaramutti.tms.fleet.api;

import com.scaramutti.tms.fleet.dto.FleetDocumentCorrectRequest;
import com.scaramutti.tms.fleet.dto.FleetDocumentRegisterRequest;
import com.scaramutti.tms.fleet.dto.FleetUnitCreateRequest;
import com.scaramutti.tms.fleet.dto.FleetUnitDeactivateRequest;
import com.scaramutti.tms.fleet.dto.FleetUnitDetailResponse;
import com.scaramutti.tms.fleet.dto.FleetUnitDocumentsResponse;
import com.scaramutti.tms.fleet.dto.FleetUnitResponse;
import com.scaramutti.tms.fleet.dto.FleetUnitUpdateRequest;
import com.scaramutti.tms.fleet.mapper.FleetUnitResourceMapper;
import com.scaramutti.tms.fleet.model.FleetUnitKind;
import com.scaramutti.tms.fleet.service.FleetDocumentService;
import com.scaramutti.tms.fleet.service.FleetUnitService;
import com.scaramutti.tms.shared.util.CacheHeaders;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import org.jboss.resteasy.reactive.RestResponse;

import java.util.List;

/**
 * Un {@code kind} que no parsea responde 404 sin cuerpo, antes que la validacion de {@code q}:
 * RESTEasy convierte los parametros antes de validarlos.
 */
@Path("/fleet-units")
@Produces(MediaType.APPLICATION_JSON)
public class FleetUnitResource {

    @Inject FleetUnitService fleetUnitService;
    @Inject FleetDocumentService fleetDocumentService;
    @Inject FleetUnitResourceMapper fleetUnitResourceMapper;

    @GET
    @RolesAllowed({"admin", "general_manager", "operations_manager", "finance_manager", "warehouse_keeper",
        "dispatcher", "sales"})
    public RestResponse<List<FleetUnitResponse>> listFleetUnits(
        @QueryParam("kind")     FleetUnitKind kind,
        @QueryParam("isActive") Boolean isActive,
        @QueryParam("q")        @Size(min = 3, max = 200) String q
    ) {
        List<FleetUnitResponse> units = fleetUnitService.listFleetUnits(
            fleetUnitResourceMapper.toListFleetUnitsQuery(kind, isActive, q)
        );
        return CacheHeaders.notStored(RestResponse.ResponseBuilder.ok(units));
    }

    @GET
    @Path("/{kind}/{id}")
    @RolesAllowed({"admin", "general_manager", "operations_manager", "finance_manager"})
    public RestResponse<FleetUnitDetailResponse> getFleetUnit(
        @PathParam("kind") FleetUnitKind kind,
        @PathParam("id")   Integer id
    ) {
        return CacheHeaders.notStored(RestResponse.ResponseBuilder.ok(fleetUnitService.getFleetUnit(kind, id)));
    }

    @GET
    @Path("/{kind}/{id}/documents")
    @RolesAllowed({"admin", "general_manager", "operations_manager", "finance_manager"})
    public RestResponse<FleetUnitDocumentsResponse> listFleetUnitDocuments(
        @PathParam("kind") FleetUnitKind kind,
        @PathParam("id")   Integer id
    ) {
        return CacheHeaders.notStored(
            RestResponse.ResponseBuilder.ok(fleetDocumentService.listFleetUnitDocuments(kind, id)));
    }

    @POST
    @Path("/{kind}/{id}/documents")
    @Consumes(MediaType.APPLICATION_JSON)
    @RolesAllowed({"admin", "general_manager", "operations_manager", "finance_manager"})
    public RestResponse<FleetUnitDocumentsResponse> registerFleetUnitDocument(
        @PathParam("kind") FleetUnitKind kind,
        @PathParam("id")   Integer id,
        @Valid @NotNull FleetDocumentRegisterRequest fleetDocumentRegisterRequest
    ) {
        FleetUnitDocumentsResponse documents = fleetDocumentService.registerFleetUnitDocument(
            fleetUnitResourceMapper.toRegisterFleetDocumentCommand(kind, id, fleetDocumentRegisterRequest));
        return CacheHeaders.notStored(RestResponse.ResponseBuilder.create(RestResponse.Status.CREATED, documents));
    }

    @PUT
    @Path("/{kind}/{id}/documents/{documentId}")
    @Consumes(MediaType.APPLICATION_JSON)
    @RolesAllowed({"admin", "general_manager", "operations_manager", "finance_manager"})
    public RestResponse<FleetUnitDocumentsResponse> correctFleetUnitDocument(
        @PathParam("kind")       FleetUnitKind kind,
        @PathParam("id")         Integer id,
        @PathParam("documentId") Long documentId,
        @Valid @NotNull FleetDocumentCorrectRequest fleetDocumentCorrectRequest
    ) {
        FleetUnitDocumentsResponse documents = fleetDocumentService.correctFleetUnitDocument(
            fleetUnitResourceMapper.toCorrectFleetDocumentCommand(kind, id, documentId, fleetDocumentCorrectRequest));
        return CacheHeaders.notStored(RestResponse.ResponseBuilder.ok(documents));
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @RolesAllowed({"admin", "general_manager", "operations_manager", "finance_manager"})
    public RestResponse<FleetUnitDetailResponse> createFleetUnit(
        @Valid @NotNull FleetUnitCreateRequest fleetUnitCreateRequest
    ) {
        FleetUnitDetailResponse created = fleetUnitService.createFleetUnit(
            fleetUnitResourceMapper.toCreateFleetUnitCommand(fleetUnitCreateRequest));
        return CacheHeaders.notStored(RestResponse.ResponseBuilder.create(RestResponse.Status.CREATED, created));
    }

    @PUT
    @Path("/{kind}/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @RolesAllowed({"admin", "general_manager", "operations_manager", "finance_manager"})
    public RestResponse<FleetUnitDetailResponse> updateFleetUnit(
        @PathParam("kind") FleetUnitKind kind,
        @PathParam("id")   Integer id,
        @Valid @NotNull FleetUnitUpdateRequest fleetUnitUpdateRequest
    ) {
        FleetUnitDetailResponse updated = fleetUnitService.updateFleetUnit(
            fleetUnitResourceMapper.toUpdateFleetUnitCommand(kind, id, fleetUnitUpdateRequest));
        return CacheHeaders.notStored(RestResponse.ResponseBuilder.ok(updated));
    }

    @POST
    @Path("/{kind}/{id}/deactivate")
    @Consumes(MediaType.APPLICATION_JSON)
    @RolesAllowed({"admin", "general_manager", "operations_manager", "finance_manager"})
    public RestResponse<FleetUnitDetailResponse> deactivateFleetUnit(
        @PathParam("kind") FleetUnitKind kind,
        @PathParam("id")   Integer id,
        @Valid @NotNull FleetUnitDeactivateRequest fleetUnitDeactivateRequest
    ) {
        FleetUnitDetailResponse deactivated = fleetUnitService.deactivateFleetUnit(
            fleetUnitResourceMapper.toDeactivateFleetUnitCommand(kind, id, fleetUnitDeactivateRequest));
        return CacheHeaders.notStored(RestResponse.ResponseBuilder.ok(deactivated));
    }

    /** Sin {@code @Consumes}: no lee cuerpo, y un {@code Content-Type} ajeno no tiene por que dar 415. */
    @POST
    @Path("/{kind}/{id}/reactivate")
    @RolesAllowed({"admin", "general_manager", "operations_manager", "finance_manager"})
    public RestResponse<FleetUnitDetailResponse> reactivateFleetUnit(
        @PathParam("kind") FleetUnitKind kind,
        @PathParam("id")   Integer id
    ) {
        return CacheHeaders.notStored(RestResponse.ResponseBuilder.ok(fleetUnitService.reactivateFleetUnit(kind, id)));
    }
}
