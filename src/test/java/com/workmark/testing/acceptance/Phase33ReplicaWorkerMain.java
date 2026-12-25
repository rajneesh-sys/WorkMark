package com.workmark.testing.acceptance;

import com.workmark.WorkMarkApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

public final class Phase33ReplicaWorkerMain {
    private Phase33ReplicaWorkerMain() {}

    public static void main(String[] args) {
        try (var ignored = new SpringApplicationBuilder(WorkMarkApplication.class)
                .web(WebApplicationType.SERVLET)
                .run(args)) {
        }
    }
}
