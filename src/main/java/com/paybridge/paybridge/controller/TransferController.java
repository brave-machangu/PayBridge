package com.paybridge.paybridge.controller;

import java.net.URI;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.paybridge.paybridge.dto.CreateTransferRequest;
import com.paybridge.paybridge.model.Transfer;
import com.paybridge.paybridge.service.TransferService;

@RestController
public class TransferController {

    private final TransferService transferService;

    public TransferController(TransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping("/transfers")
    public ResponseEntity<Transfer> createTransfer(@RequestBody CreateTransferRequest request) {
        Transfer transfer = transferService.createTransfer(request);
        return ResponseEntity.created(URI.create("/transfers/" + transfer.id())).body(transfer);
    }

    @GetMapping("/transfers/{id}")
    public Transfer getTransfer(@PathVariable long id) {
        return transferService.getTransfer(id);
    }

    @PatchMapping("/transfers/{id}/cancel")
    public Transfer cancelTransfer(@PathVariable long id) {
        return transferService.cancelTransfer(id);
    }

    @GetMapping("/customers/{id}/transfers")
    public List<Transfer> listCustomerTransfers(@PathVariable long id,
                                                @RequestParam(required = false) String status) {
        return transferService.listCustomerTransfers(id, status);
    }
}
