package com.trackpro.reporting;

import com.trackpro.service.FuelReportService;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ReportFileWriter {
    private ReportFileWriter() {}
    public static String csv(FuelReportService.Definition definition,List<Map<String,Object>> rows){var output=new StringBuilder("\uFEFF");output.append(definition.columns().stream().map(column->csvCell(column.label())).collect(java.util.stream.Collectors.joining(","))).append("\r\n");for(var row:rows)output.append(definition.columns().stream().map(column->csvCell(row.get(column.key()))).collect(java.util.stream.Collectors.joining(","))).append("\r\n");return output.toString();}
    private static String csvCell(Object value){String text=value==null?"":value.toString();if(text.matches("^[=+@\\-\\t\\r].*"))text="'"+text;return "\""+text.replace("\"","\"\"")+"\"";}
    public static byte[] xlsx(FuelReportService.Definition definition,List<Map<String,Object>> rows) throws java.io.IOException {
        var bytes=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(bytes,StandardCharsets.UTF_8)){
            entry(zip,"[Content_Types].xml","<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>");
            entry(zip,"_rels/.rels","<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
            entry(zip,"xl/workbook.xml","<?xml version=\"1.0\" encoding=\"UTF-8\"?><workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Report\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            entry(zip,"xl/_rels/workbook.xml.rels","<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
            var sheet=new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData><row r=\"1\">");
            definition.columns().forEach(column->sheet.append("<c t=\"inlineStr\"><is><t>").append(xml(column.label())).append("</t></is></c>"));sheet.append("</row>");int index=2;for(var row:rows){sheet.append("<row r=\"").append(index++).append("\">");for(var column:definition.columns()){Object value=row.get(column.key());if(value instanceof Number number&&Double.isFinite(number.doubleValue()))sheet.append("<c t=\"n\"><v>").append(number).append("</v></c>");else sheet.append("<c t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(xml(value==null?"":value.toString())).append("</t></is></c>");}sheet.append("</row>");}sheet.append("</sheetData></worksheet>");entry(zip,"xl/worksheets/sheet1.xml",sheet.toString());
        }return bytes.toByteArray();
    }
    private static void entry(ZipOutputStream zip,String name,String value) throws java.io.IOException {zip.putNextEntry(new ZipEntry(name));zip.write(value.getBytes(StandardCharsets.UTF_8));zip.closeEntry();}
    private static String xml(String value){return value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;").replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]","");}
}
