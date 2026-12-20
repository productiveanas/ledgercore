package com.productiveanas.ledgercore.api;

import com.productiveanas.ledgercore.api.LedgerDtos.*;
import com.productiveanas.ledgercore.domain.Account;
import com.productiveanas.ledgercore.service.Iso20022XmlExporter;
import com.productiveanas.ledgercore.service.LedgerService;
import com.productiveanas.ledgercore.service.LedgerService.InvariantReport;
import com.productiveanas.ledgercore.service.LedgerService.TransferCommand;
import com.productiveanas.ledgercore.service.LedgerService.TransferResult;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class LedgerController {

    private final LedgerService ledgerService;
    private final Iso20022XmlExporter xmlExporter;

    public LedgerController(LedgerService ledgerService, Iso20022XmlExporter xmlExporter) {
        this.ledgerService = ledgerService;
        this.xmlExporter = xmlExporter;
    }

    @PostMapping("/accounts")
    public ResponseEntity<AccountResponse> createAccount(@Valid @RequestBody CreateAccountRequest req) {
        Account created = ledgerService.createAccount(
                req.id(), req.ownerName(), req.currency(), req.initialBalanceMinor());
        return ResponseEntity.status(HttpStatus.CREATED).body(AccountResponse.from(created));
    }

    @GetMapping("/accounts")
    public List<AccountResponse> listAccounts() {
        return ledgerService.listAccounts().stream().map(AccountResponse::from).toList();
    }

    @GetMapping("/accounts/{id}")
    public AccountResponse getAccount(@PathVariable String id) {
        return AccountResponse.from(ledgerService.getAccount(id));
    }

    @PostMapping("/transfers")
    public ResponseEntity<TransferResponse> transfer(@Valid @RequestBody TransferRequest req) {
        TransferResult result = ledgerService.transfer(new TransferCommand(
                req.idempotencyKey(),
                req.sourceAccountId(),
                req.destinationAccountId(),
                req.amountMinor(),
                req.currency(),
                req.reference()
        ));
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .body(TransferResponse.from(result.entry(), result.lines(), result.replayed()));
    }

    @GetMapping("/entries/{entryId}")
    public TransferResponse getEntry(@PathVariable String entryId) {
        TransferResult result = ledgerService.getEntry(entryId);
        return TransferResponse.from(result.entry(), result.lines(), false);
    }

    @GetMapping(value = "/entries/{entryId}/pacs008", produces = MediaType.APPLICATION_XML_VALUE)
    public ResponseEntity<String> exportPacs008(@PathVariable String entryId) {
        TransferResult result = ledgerService.getEntry(entryId);
        Account debtor = ledgerService.getAccount(result.entry().getSourceAccountId());
        Account creditor = ledgerService.getAccount(result.entry().getDestinationAccountId());
        String xml = xmlExporter.exportPacs008(result.entry(), debtor, creditor);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_XML).body(xml);
    }

    @GetMapping("/audit/invariant")
    public InvariantReport auditInvariant() {
        return ledgerService.verifyGlobalInvariant();
    }
}
