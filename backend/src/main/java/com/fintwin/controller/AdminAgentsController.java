package com.fintwin.controller;

import com.fintwin.service.AdminAgentsService;
import com.fintwin.service.AdminBriefingService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Admin → AI Agents and the briefing on Overview. ADMIN only (SecurityConfig: /api/v1/admin/**). */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminAgentsController {

    private final AdminAgentsService agents;
    private final AdminBriefingService briefing;

    public AdminAgentsController(AdminAgentsService agents, AdminBriefingService briefing) {
        this.agents = agents;
        this.briefing = briefing;
    }

    @GetMapping("/agents")
    public List<AdminAgentsService.Agent> agents() {
        return agents.agents();
    }

    /** Cached for 30 minutes; ?refresh=true works it out again. */
    @GetMapping("/briefing")
    public AdminBriefingService.Briefing briefing(@RequestParam(defaultValue = "false") boolean refresh) {
        return briefing.briefing(refresh);
    }
}
