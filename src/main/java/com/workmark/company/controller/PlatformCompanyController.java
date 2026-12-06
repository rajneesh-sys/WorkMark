package com.workmark.company.controller;

import com.workmark.common.response.ApiResponse;
import com.workmark.common.response.PageResponse;
import com.workmark.company.dto.CompanyView;
import com.workmark.company.dto.PlatformCompanyDtos.CompanyDetails;
import com.workmark.company.dto.PlatformCompanyDtos.History;
import com.workmark.company.dto.PlatformCompanyDtos.LifecycleRequest;
import com.workmark.company.dto.PlatformCompanyDtos.Summary;
import com.workmark.company.entity.CompanyStatus;
import com.workmark.company.service.CompanyService;
import com.workmark.company.service.CompanyActivationService;
import com.workmark.company.service.PlatformCompanyDirectory;
import com.workmark.security.CurrentTenant;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/companies")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformCompanyController {
    private final PlatformCompanyDirectory directory;
    private final CompanyService companies;
    private final CurrentTenant tenant;
    private final CompanyActivationService activation;

    public PlatformCompanyController(PlatformCompanyDirectory directory, CompanyService companies,
                                     CurrentTenant tenant, CompanyActivationService activation) {
        this.directory = directory;
        this.companies = companies;
        this.tenant = tenant;
        this.activation = activation;
    }

    @GetMapping
    public ApiResponse<PageResponse<CompanyDetails>> list(
            @RequestParam(required = false) String search, @RequestParam(required = false) String status,
            @PageableDefault(size = 20) Pageable pageable) {
        return ApiResponse.ok("Companies", PageResponse.from(directory.list(search, status, pageable)));
    }

    @GetMapping("/summary")
    public ApiResponse<Summary> summary() {
        return ApiResponse.ok("Company summary", directory.summary());
    }

    @GetMapping("/{id}")
    public ApiResponse<CompanyDetails> get(@PathVariable UUID id) {
        return ApiResponse.ok("Company details", directory.get(id));
    }

    @GetMapping("/{id}/history")
    public ApiResponse<List<History>> history(@PathVariable UUID id) {
        return ApiResponse.ok("Company history", directory.history(id));
    }

    @PostMapping("/{id}/admin/activation/resend")
    public ApiResponse<Void> resendActivation(@PathVariable UUID id) {
        activation.resend(id, tenant.user());
        return ApiResponse.ok("Activation instructions queued", null);
    }

    @PostMapping("/{id}/suspend")
    public ApiResponse<CompanyView> suspend(@PathVariable UUID id, @Valid @RequestBody LifecycleRequest request) {
        return transition(id, CompanyStatus.INACTIVE, CompanyStatus.ACTIVE, request);
    }

    @PostMapping("/{id}/reactivate")
    public ApiResponse<CompanyView> reactivate(@PathVariable UUID id, @Valid @RequestBody LifecycleRequest request) {
        return transition(id, CompanyStatus.ACTIVE, CompanyStatus.INACTIVE, request);
    }

    @PostMapping("/{id}/archive")
    public ApiResponse<CompanyView> archive(@PathVariable UUID id, @Valid @RequestBody LifecycleRequest request) {
        return transition(id, CompanyStatus.ARCHIVED, null, request);
    }

    @PostMapping("/{id}/restore")
    public ApiResponse<CompanyView> restore(@PathVariable UUID id, @Valid @RequestBody LifecycleRequest request) {
        return transition(id, CompanyStatus.INACTIVE, CompanyStatus.ARCHIVED, request);
    }

    private ApiResponse<CompanyView> transition(UUID id, CompanyStatus status, CompanyStatus requiredPrevious,
                                                LifecycleRequest request) {
        return ApiResponse.ok("Company status updated",
                companies.transition(id, status, request.reason(), tenant.user(), requiredPrevious));
    }
}
