package com.productiveanas.ledgercore.service;

import com.productiveanas.ledgercore.config.LedgerProperties;
import com.productiveanas.ledgercore.domain.Account;
import com.productiveanas.ledgercore.domain.JournalEntry;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

@Component
public class Iso20022XmlExporter {

    private static final DateTimeFormatter ISO_UTC =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    private final LedgerProperties properties;

    public Iso20022XmlExporter(LedgerProperties properties) {
        this.properties = properties;
    }

    public String exportPacs008(JournalEntry entry, Account debtor, Account creditor) {
        String bic = escapeXml(properties.institution().bic());
        String amountDecimal = BigDecimal.valueOf(entry.getAmountMinor(), 2).toPlainString();
        String createdAt = ISO_UTC.format(entry.getCreatedAt());
        String msgId = escapeXml(entry.getId());
        String endToEndId = escapeXml(entry.getIdempotencyKey());
        String currency = escapeXml(entry.getCurrency());
        String debtorName = escapeXml(debtor.getOwnerName());
        String debtorId = escapeXml(debtor.getId());
        String creditorName = escapeXml(creditor.getOwnerName());
        String creditorId = escapeXml(creditor.getId());
        String remittance = escapeXml(entry.getReference());

        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:pacs.008.001.08">
                  <FIToFICstmrCdtTrf>
                    <GrpHdr>
                      <MsgId>%s</MsgId>
                      <CreDtTm>%s</CreDtTm>
                      <NbOfTxs>1</NbOfTxs>
                      <SttlmInf>
                        <SttlmMtd>CLRG</SttlmMtd>
                      </SttlmInf>
                    </GrpHdr>
                    <CdtTrfTxInf>
                      <PmtId>
                        <EndToEndId>%s</EndToEndId>
                        <TxId>%s</TxId>
                      </PmtId>
                      <IntrBkSttlmAmt Ccy="%s">%s</IntrBkSttlmAmt>
                      <ChrgBr>SLEV</ChrgBr>
                      <Dbtr>
                        <Nm>%s</Nm>
                      </Dbtr>
                      <DbtrAcct>
                        <Id>
                          <Othr>
                            <Id>%s</Id>
                          </Othr>
                        </Id>
                      </DbtrAcct>
                      <DbtrAgt>
                        <FinInstnId>
                          <BICFI>%s</BICFI>
                        </FinInstnId>
                      </DbtrAgt>
                      <CdtrAgt>
                        <FinInstnId>
                          <BICFI>%s</BICFI>
                        </FinInstnId>
                      </CdtrAgt>
                      <Cdtr>
                        <Nm>%s</Nm>
                      </Cdtr>
                      <CdtrAcct>
                        <Id>
                          <Othr>
                            <Id>%s</Id>
                          </Othr>
                        </Id>
                      </CdtrAcct>
                      <RmtInf>
                        <Ustrd>%s</Ustrd>
                      </RmtInf>
                    </CdtTrfTxInf>
                  </FIToFICstmrCdtTrf>
                </Document>
                """.formatted(
                msgId, createdAt, endToEndId, msgId, currency, amountDecimal,
                debtorName, debtorId, bic, bic, creditorName, creditorId, remittance
        );
    }

    static String escapeXml(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }
}
