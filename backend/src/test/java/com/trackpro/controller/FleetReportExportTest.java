package com.trackpro.controller;

import com.trackpro.service.FuelReportService;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FleetReportExportTest {
    private final FuelReportService.Definition definition=new FuelReportService.Definition("test","Report","",List.of(new FuelReportService.Column("name","Vehicle",false),new FuelReportService.Column("amount","Litres",true)));
    @Test void csvEscapesFormulasQuotesAndLineBreaks(){
        var csv=FleetReportController.csv(definition,List.of(Map.of("name","=SUM(1,2)","amount",12),Map.of("name","A\"B\nC","amount",4)));
        assertTrue(csv.startsWith("\uFEFF"));assertTrue(csv.contains("\"'=SUM(1,2)\""));assertTrue(csv.contains("\"A\"\"B\nC\""));
    }
    @Test void workbookIsValidXmlAndStoresTextAndNumbersSeparately() throws Exception {
        var bytes=FleetReportController.xlsx(definition,List.of(Map.of("name","=A1 < & >","amount",12.5)));
        var entries=new HashMap<String,String>();var factory=DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
        try(var zip=new ZipInputStream(new ByteArrayInputStream(bytes))){for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()){
            byte[] xml=zip.readAllBytes();factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));entries.put(entry.getName(),new String(xml,StandardCharsets.UTF_8));
        }}
        assertEquals(5,entries.size());var sheet=entries.get("xl/worksheets/sheet1.xml");assertTrue(sheet.contains("=A1 &lt; &amp; &gt;"));assertTrue(sheet.contains("<c t=\"n\"><v>12.5</v>"));assertFalse(sheet.contains("<f>"));
    }
}
