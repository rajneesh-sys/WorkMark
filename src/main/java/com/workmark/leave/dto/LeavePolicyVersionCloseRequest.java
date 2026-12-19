package com.workmark.leave.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record LeavePolicyVersionCloseRequest(@NotNull LocalDate lastEffectiveDate) {}
