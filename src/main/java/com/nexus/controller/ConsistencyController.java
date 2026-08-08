package com.nexus.controller;

import com.nexus.model.ConsistencyRecord;
import com.nexus.service.ConsistencyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/consistency")
public class ConsistencyController {

    @Autowired
    private ConsistencyService consistencyService;

    @GetMapping
    public List<ConsistencyRecord> listRecords() {
        return consistencyService.getAllRecords();
    }

    @PostMapping("/check")
    public ResponseEntity<List<ConsistencyRecord>> checkNow() {
        List<ConsistencyRecord> results = consistencyService.checkConsistency();
        return ResponseEntity.ok(results);
    }
}
