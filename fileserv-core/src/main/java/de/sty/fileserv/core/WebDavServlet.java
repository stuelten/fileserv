package de.sty.fileserv.core;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;

import java.io.*;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.xml.parsers.DocumentBuilderFactory;

import static de.sty.fileserv.core.WebDavConstants.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

/**
 * WebDAV servlet implementation. Does the heavy lifting.
 */
public class WebDavServlet extends HttpServlet {

    private static final Logger LOG = LoggerFactory.getLogger(WebDavServlet.class);

    /** The parameter used in ServletConfig for storage type. */
    public static final String STORAGE_TYPE = "storage-type";
    /** The parameter used in ServletConfig for storage config. */
    public static final String STORAGE_CONFIG = "storage-config";

    /** The storage to use */
    protected Storage storage;

    /** The authorizator to use */
    protected Authorizator authorizator;

    /** Holds all locks in memory. */
    private final LockManager locks = new LockManager();

    protected static final DateTimeFormatter HTTP_DATE =
            DateTimeFormatter.RFC_1123_DATE_TIME.withZone(ZoneOffset.UTC);


    @Override
    public void init(ServletConfig config) throws ServletException {
        super.init(config);
        // storage should be set by the caller (FileServApp) or initialized here if needed
        // For backward compatibility or default behavior if not set:
        if (storage == null) {
            String dataDir = config.getInitParameter("data");
            if (dataDir != null) {
                storage = new FileStorage(Path.of(dataDir));
            } else {
                throw new ServletException("Storage not initialized and 'data' init-param missing");
            }
        }
    }

    public void setStorage(Storage storage) {
        this.storage = storage;
    }

    public void setAuthorizator(Authorizator authorizator) {
        this.authorizator = authorizator;
    }

    // --- Core dispatch ---------------------------------------------------------

    @Override protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException, ServletException {
        if (!checkAuthorization(req, resp)) return;

        String method = req.getMethod();
        switch (method) {
            case METHOD_OPTIONS  -> doOptions(req, resp);
            case METHOD_PROPFIND -> doPropFind(req, resp);
            case METHOD_MKCOL    -> doMkCol(req, resp);
            case METHOD_MOVE     -> doMove(req, resp);
            case METHOD_COPY     -> doCopy(req, resp);
            case METHOD_LOCK     -> doLock(req, resp);
            case METHOD_UNLOCK   -> doUnlock(req, resp);
            default -> super.service(req, resp); // GET/HEAD/PUT/DELETE handled by overrides
        }
    }

    @Override protected void doOptions(HttpServletRequest req, HttpServletResponse resp) {
        resp.setStatus(SC_200_OK);
        resp.setHeader(HEADER_DAV, "1,2");                 // advertise Class 2
        resp.setHeader(HEADER_MS_AUTHOR_VIA, HEADER_DAV);       // helps some MS clients
        resp.setHeader(HEADER_ALLOW,
                METHOD_OPTIONS + ", " + METHOD_PROPFIND + ", " + METHOD_GET + ", " + METHOD_HEAD + ", " +
                METHOD_PUT + ", " + METHOD_DELETE + ", " + METHOD_MKCOL + ", " + METHOD_MOVE + ", " +
                METHOD_COPY + ", " + METHOD_LOCK + ", " + METHOD_UNLOCK);
    }

    @Override protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        StorageResource res = resolve(req);
        if (!res.exists()) { resp.sendError(SC_404_NOT_FOUND); return; }
        if (res.isDirectory()) { resp.sendError(SC_405_METHOD_NOT_ALLOWED); return; }

        resp.setStatus(SC_200_OK);
        resp.setHeader(HEADER_ETAG, res.etag());
        resp.setHeader(HEADER_LAST_MODIFIED, HTTP_DATE.format(res.lastModified()));
        resp.setContentLengthLong(res.size());

        try (InputStream in = res.inputStream(); OutputStream out = resp.getOutputStream()) {
            in.transferTo(out);
        }
    }

    @Override protected void doHead(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        StorageResource res = resolve(req);
        if (!res.exists()) { resp.sendError(SC_404_NOT_FOUND); return; }
        if (res.isDirectory()) { resp.sendError(SC_405_METHOD_NOT_ALLOWED); return; }

        resp.setStatus(SC_200_OK);
        resp.setHeader(HEADER_ETAG, res.etag());
        resp.setHeader(HEADER_LAST_MODIFIED, HTTP_DATE.format(res.lastModified()));
        resp.setContentLengthLong(res.size());
    }

    @Override protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = getPath(req);
        if (!checkWriteLock(req, resp, path)) return;

        boolean existed;
        try (InputStream in = req.getInputStream()) {
            existed = !storage.put(path, in);
        }

        resp.setStatus(existed ? SC_204_NO_CONTENT : SC_201_CREATED);
    }

    @Override protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = getPath(req);
        if (!checkWriteLock(req, resp, path)) return;

        StorageResource res = storage.resolve(path);
        if (!res.exists()) { resp.sendError(SC_404_NOT_FOUND); return; }
        
        storage.delete(path);
        resp.setStatus(SC_204_NO_CONTENT);
    }

    // --- WebDAV methods --------------------------------------------------------

    protected void doMkCol(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = getPath(req);
        if (!checkWriteLock(req, resp, path)) return;

        StorageResource res = storage.resolve(path);
        if (res.exists()) { resp.sendError(SC_405_METHOD_NOT_ALLOWED); return; }
        storage.mkcol(path);
        resp.setStatus(SC_201_CREATED);
    }

    protected void doMove(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String src = getPath(req);
        if (!checkWriteLock(req, resp, src)) return;
        String dst = getDestinationPath(req, resp);
        if (dst == null) return;

        storage.move(src, dst);
        resp.setStatus(SC_201_CREATED);
    }

    protected void doCopy(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String src = getPath(req);
        String dst = getDestinationPath(req, resp);
        if (dst == null) return;

        storage.copy(src, dst);
        resp.setStatus(SC_201_CREATED);
    }

    protected void doPropFind(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        StorageResource res = resolve(req);
        if (!res.exists()) { resp.sendError(SC_404_NOT_FOUND); return; }

        int depth = parseDepth(req.getHeader(HEADER_DEPTH)); // 0 or 1 enough for Finder/Explorer listing

        resp.setStatus(SC_207_MULTI_STATUS);
        resp.setContentType(CONTENT_TYPE_XML);

        StringBuilder xml = new StringBuilder();
        xml.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
                .append("<D:multistatus xmlns:D=\"").append(DAV_NAMESPACE).append("\">");

        // self
        xml.append(propResponse(req, res, hrefFor(req, res)));

        if (depth >= 1 && res.isDirectory()) {
            for (StorageResource child : res.list()) {
                xml.append(propResponse(req, child, hrefFor(req, child)));
            }
        }

        xml.append("</D:multistatus>");
        resp.getWriter().write(xml.toString());
    }

    protected void doLock(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = getPath(req);
        // LOCK is also used to create lock on non-existing resources (lock-null resources).

        long timeout = parseTimeoutSeconds(req.getHeader(HEADER_TIMEOUT));
        int depth = parseDepth(req.getHeader(HEADER_DEPTH));

        String owner = parseLockOwner(req); // optional
        var lock = locks.createOrRefreshExclusiveLock(path, owner, timeout, depth);

        resp.setStatus(SC_200_OK);
        resp.setHeader(HEADER_DAV, "1,2");
        resp.setHeader(HEADER_LOCK_TOKEN, "<" + lock.token() + ">");
        resp.setContentType(CONTENT_TYPE_XML);

        // Minimal lockdiscovery response
        //noinspection ConcatenationWithEmptyString
        String body = ""
                + "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<D:prop xmlns:D=\"" + DAV_NAMESPACE + "\">"
                + "  <D:lockdiscovery>"
                + "    <D:activelock>"
                + "      <D:locktype><D:write/></D:locktype>"
                + "      <D:lockscope><D:exclusive/></D:lockscope>"
                + "      <D:depth>" + (depth == Integer.MAX_VALUE ? INFINITY : depth) + "</D:depth>"
                + "      <D:timeout>" + TIMEOUT_SECOND + timeout + "</D:timeout>"
                + "      <D:locktoken><D:href>" + lock.token() + "</D:href></D:locktoken>"
                + "    </D:activelock>"
                + "  </D:lockdiscovery>"
                + "</D:prop>";

        resp.getWriter().write(body);
    }

    protected void doUnlock(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = getPath(req);
        String token = extractLockToken(req.getHeader(HEADER_LOCK_TOKEN));
        if (token == null) { resp.sendError(SC_400_BAD_REQUEST, "Missing Lock-Token"); return; }

        boolean ok = locks.unlock(token, path);
        if (!ok) { resp.sendError(SC_409_CONFLICT, "Lock token mismatch"); return; }

        resp.setStatus(SC_204_NO_CONTENT);
    }

    // --- Authorization ---------------------------------------------------------

    protected boolean checkAuthorization(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (authorizator == null) return true;

        String remoteUser = req.getRemoteUser();
        User user = remoteUser != null ? new User(remoteUser) : null;
        
        String path = getPath(req);
        String method = req.getMethod();
        
        Authorizator.Permission perm = getRequiredPermission(method);

        if (!authorizator.isAuthorized(user, path, perm)) {
            resp.sendError(SC_403_FORBIDDEN, "Permission denied");
            return false;
        }

        // Special case for MOVE/COPY: check destination too
        if (METHOD_MOVE.equals(method) || METHOD_COPY.equals(method)) {
            String dest = getDestinationPath(req, resp);
            if (dest == null) return false; // Already sent error
            if (!authorizator.isAuthorized(user, dest, Authorizator.Permission.BIND)) {
                resp.sendError(SC_403_FORBIDDEN, "Permission denied for destination");
                return false;
            }
        }

        return true;
    }

    protected Authorizator.Permission getRequiredPermission(String method) {
        return switch (method) {
            case METHOD_GET, METHOD_HEAD, METHOD_OPTIONS, METHOD_PROPFIND -> Authorizator.Permission.READ;
            case METHOD_PUT -> Authorizator.Permission.WRITE;
            case METHOD_MKCOL -> Authorizator.Permission.MKCOL;
            case METHOD_DELETE -> Authorizator.Permission.DELETE;
            case METHOD_MOVE -> Authorizator.Permission.UNBIND; // MOVE is UNBIND from src and BIND to dst
            case METHOD_COPY -> Authorizator.Permission.BIND;   // COPY is BIND to dst
            case METHOD_LOCK, METHOD_UNLOCK -> Authorizator.Permission.WRITE;
            default -> Authorizator.Permission.READ;
        };
    }

    // --- Helpers ---------------------------------------------------------------

    protected String getPath(HttpServletRequest req) {
        String raw = Optional.ofNullable(req.getPathInfo()).orElse("/");
        return URLDecoder.decode(raw, StandardCharsets.UTF_8);
    }

    protected StorageResource resolve(HttpServletRequest req) {
        return storage.resolve(getPath(req));
    }

    protected String getDestinationPath(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String dest = req.getHeader(HEADER_DESTINATION);
        if (dest == null) { resp.sendError(SC_400_BAD_REQUEST, "Missing Destination"); return null; }

        String pathPart = dest;

        // If absolute URL, keep only path+query part
        int schemeIdx = dest.indexOf("://");
        if (schemeIdx >= 0) {
            int firstSlash = dest.indexOf('/', schemeIdx + 3);
            pathPart = (firstSlash >= 0) ? dest.substring(firstSlash) : "/";
        }

        // Drop query/fragment if present
        int q = pathPart.indexOf('?');
        if (q >= 0) pathPart = pathPart.substring(0, q);
        int hash = pathPart.indexOf('#');
        if (hash >= 0) pathPart = pathPart.substring(0, hash);

        String decoded = java.net.URLDecoder.decode(pathPart, java.nio.charset.StandardCharsets.UTF_8);

        // If proxy adds a prefix (e.g. /webdav), strip it
        String xfPrefix = req.getHeader("X-Forwarded-Prefix");
        if (xfPrefix != null && !xfPrefix.isBlank()) {
            String prefix = xfPrefix.trim();
            if (!prefix.startsWith("/")) prefix = "/" + prefix;
            if (prefix.endsWith("/")) prefix = prefix.substring(0, prefix.length() - 1);

            if (decoded.startsWith(prefix + "/")) {
                decoded = decoded.substring(prefix.length());
            } else if (decoded.equals(prefix)) {
                decoded = "/";
            }
        }
        return decoded;
    }

    protected String hrefFor(HttpServletRequest req, StorageResource res) {
        // build href relative to servlet dataDir
        String ctx = req.getContextPath() == null ? "" : req.getContextPath();
        String base = ctx + "/";
        String rel = res.getPath();
        if (rel.startsWith("/")) rel = rel.substring(1);
        String href = base + rel.replace(File.separatorChar, '/');
        if (res.isDirectory() && !href.endsWith("/")) href += "/";
        if (!href.startsWith("/")) href = "/" + href;
        return href;
    }

    protected String propResponse(HttpServletRequest req, StorageResource res, String href) throws IOException {
        boolean dir = res.isDirectory();
        long size = dir ? 0 : res.size();
        String fileName = res.getPath().substring(res.getPath().lastIndexOf("/") + 1);

        StringBuilder sb = new StringBuilder();
        // Appends display name to XML response
        sb.append("<D:response>")
                .append("<D:href>").append(escapeXml(href)).append("</D:href>")
                .append("<D:propstat><D:prop>")
                .append("<D:displayname>").append(escapeXml(fileName)).append("</D:displayname>")
                .append("<D:getlastmodified>").append(HTTP_DATE.format(res.lastModified())).append("</D:getlastmodified>")
                .append("<D:getetag>").append(escapeXml(res.etag())).append("</D:getetag>")
                .append("<D:resourcetype>").append(dir ? "<D:collection/>" : "").append("</D:resourcetype>")
                .append("<D:getcontentlength>").append(size).append("</D:getcontentlength>");

        // Lock discovery if locked
        locks.getActiveLock(res.getPath()).ifPresent(l -> {
            sb.append("<D:lockdiscovery><D:activelock>")
                    .append("<D:locktype><D:write/></D:locktype>")
                    .append("<D:lockscope><D:exclusive/></D:lockscope>")
                    .append("<D:depth>").append(l.depth() == Integer.MAX_VALUE ? INFINITY : l.depth()).append("</D:depth>")
                    .append("<D:timeout>").append(TIMEOUT_SECOND).append(Math.max(1, (l.expiresAt().getEpochSecond() - Instant.now().getEpochSecond()))).append("</D:timeout>")
                    .append("<D:locktoken><D:href>").append(escapeXml(l.token())).append("</D:href></D:locktoken>")
                    .append("</D:activelock></D:lockdiscovery>");
        });

        sb.append("</D:prop><D:status>").append(PROTOCOL_HTTP_1_1).append(" ").append(SC_200_OK).append(" OK</D:status></D:propstat>")
                .append("</D:response>");
        return sb.toString();
    }

    protected boolean checkWriteLock(HttpServletRequest req, HttpServletResponse resp, String path) throws IOException {
        // If the resource is locked, require correct token in If: or Lock-Token:
        var lockOpt = locks.getActiveLock(path);
        if (lockOpt.isEmpty()) return true;

        String expected = lockOpt.get().token();
        String ifHeader = req.getHeader(HEADER_IF);
        String lockTokenHeader = extractLockToken(req.getHeader(HEADER_LOCK_TOKEN));

        if (containsToken(ifHeader, expected) || (lockTokenHeader != null && lockTokenHeader.equals(expected))) {
            return true;
        }

        resp.sendError(SC_423_LOCKED, "Locked");
        return false;
    }

    protected static boolean containsToken(String ifHeader, String token) {
        if (ifHeader == null) return false;
        return ifHeader.contains(token);
    }

    protected static String extractLockToken(String headerVal) {
        if (headerVal == null) return null;
        // formats: <opaquelocktoken:...>
        String s = headerVal.trim();
        if (s.startsWith("<") && s.endsWith(">")) s = s.substring(1, s.length() - 1);
        return s;
    }

    protected static int parseDepth(String depth) {
        if (depth == null) return 0;
        String d = depth.trim().toLowerCase(Locale.ROOT);
        if (INFINITY.equals(d)) return Integer.MAX_VALUE;
        try { return Integer.parseInt(d); } catch (Exception e) {
            LOG.info("Ignore exception while parsing Depth header: {}", depth, e);
            return 0;
        }
    }

    protected static long parseTimeoutSeconds(String timeout) {
        if (timeout == null) return 600;
        // formats: Second-600, Infinite
        String t = timeout.trim();
        if (t.equalsIgnoreCase(TIMEOUT_INFINITE)) return 86400;
        int i = t.indexOf(TIMEOUT_SECOND);
        if (i >= 0) {
            try { return Long.parseLong(t.substring(i + TIMEOUT_SECOND.length())); } catch (Exception e) {
                LOG.info("Ignore exception while parsing Timeout header: {}", timeout, e);
            }
        }
        return 600;
    }

    protected static String parseLockOwner(HttpServletRequest req) {
        // Try to parse <D:owner> from LOCK request body (optional)
        if (req.getContentLength() == 0) {
            return "";
        }

        try (InputStream rawIn = req.getInputStream()) {
            if (rawIn == null) return "";

            // Read ahead to see if there is any non-whitespace content
            PushbackInputStream in = new PushbackInputStream(rawIn, 1);
            int b;
            while ((b = in.read()) != -1) {
                if (!Character.isWhitespace(b)) {
                    in.unread(b);
                    break;
                }
            }

            if (b == -1) {
                return ""; // only whitespace or empty
            }

            var factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            var builder = factory.newDocumentBuilder();

            Document doc = builder.parse(in);
            NodeList owners = doc.getElementsByTagNameNS("DAV:", "owner");
            if (owners.getLength() > 0) return owners.item(0).getTextContent();
        } catch (Exception e) {
            LOG.warn("Failed to parse lock owner from request body", e);
        }
        return "";
    }

    protected static String escapeXml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    protected static String pathKey(Path p) {
        // stable lock key for resource
        return p.toAbsolutePath().normalize().toString().replace('\\', '/');
    }
}
