package com.policy.enforcer;

import com.policy.enforcer.api.EnforcerController;
import com.policy.enforcer.api.SessionController;
import io.javalin.Javalin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Application entry point. Registers all HTTP routes for the Enforcer and Session modules.
 */
public class Main {

    private static final Logger log = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) {
        var app = Javalin.create(config -> {
            config.bundledPlugins.enableCors(cors -> cors.addRule(it -> it.anyHost()));
        }).start(8080);

        var enforcerController = new EnforcerController();
        var sessionController = new SessionController();

        // Enforcer routes
        app.post("/api/enforcer/start", enforcerController::start);
        app.post("/api/enforcer/message", enforcerController::message);
        app.post("/api/enforcer/confirm", enforcerController::confirm);

        // Session routes
        app.post("/api/session/start", sessionController::start);
        app.post("/api/session/{id}/tool-result", sessionController::submitToolResult);
        app.get("/api/session/{id}", sessionController::getState);

        log.info("Policy Enforcer started on port 8080");
    }
}
