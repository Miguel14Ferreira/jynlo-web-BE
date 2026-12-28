package com.example.desporto24.exception;
import com.example.desporto24.domain.HttpResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.crossstore.ChangeSetPersister;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.server.ResponseStatusException;
import jakarta.persistence.NoResultException;
import java.io.IOException;
import org.springframework.security.access.AccessDeniedException;
import java.util.Objects;

import static com.example.desporto24.constant.UserImplConstant.*;
import static org.springframework.http.HttpStatus.*;

@Slf4j
@RestControllerAdvice
public class ExceptionHandling {

    protected static final String ACCOUNT_LOCKED = "A tua conta foi bloqueada. Por favor contacta a administração pelo email: geral@jynlosports.com";
    protected static final String METHOD_IS_NOT_ALLOWED = "This request method is not allowed on this endpoint. Please send a '%s' request";
    protected static final String INTERNAL_SERVER_ERROR_MSG = "Ocorreu um erro ao processar o pedido";
    protected static final String INCORRECT_CREDENTIALS = "Nome de utilizador ou password incorretos, por favor tenta novamente.";
    protected static final String ACCOUNT_DISABLED = "A tua conta foi desativada. Se isto é um erro, por favor contacta a administração pelo email: geral@jynlosports.com";
    protected static final String ERROR_PROCESSING_FILE = "Um erro ocorreu a processar o ficheiro";
    protected static final String NOT_ENOUGH_PERMISSION = "Não tens permissões suficientes.";
    protected static final String TOKEN_NOT_VERIFIED = "O teu email ainda não está verificado, por favor verifica o teu email";
    protected static final String ERROR_PATH = "/error";
    protected static final String ALREADY_FRIENDS = "Este perfil já está nos teus contactos.";

    @ExceptionHandler(CommunityInvitePendingException.class)
    public ResponseEntity<HttpResponse> communityInvitePending(
            CommunityInvitePendingException exception) {
        return createHttpResponse(CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(AccountDeletionBlockedException.class)
    public ResponseEntity<HttpResponse> accountDeletionBlocked(
            AccountDeletionBlockedException exception) {
        return createHttpResponse(CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(AccountDisabledException.class)
    public ResponseEntity<HttpResponse> accountDisabledException(){
        return createHttpResponse(BAD_REQUEST,ACCOUNT_DISABLED);
    }

    @ExceptionHandler(RequestFriendException.class)
    public ResponseEntity<HttpResponse> alreadyFriends(){
        return createHttpResponse(BAD_REQUEST,ALREADY_FRIENDS);
    }

    @ExceptionHandler(BadCredentialsException.class)
    public ResponseEntity<HttpResponse> badCredentialsException(){
        return createHttpResponse(BAD_REQUEST,INCORRECT_CREDENTIALS);
    }

    @ExceptionHandler(ChatBlockedException.class)
    public ResponseEntity<HttpResponse> blockedChatException(){
        return createHttpResponse(UNAUTHORIZED,CHAT_BLOCKED);
    }

    // Membership guards throw Spring Security's AccessDeniedException, not
    // java.nio.file.AccessDeniedException. Never map denied chat reads to 500.
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<HttpResponse> accessDeniedException(){
        return createHttpResponse(FORBIDDEN,NOT_ENOUGH_PERMISSION);
    }

    // Community services use SecurityException for membership/role denials.
    // Without this handler, the generic Exception handler returns HTTP 500.
    @ExceptionHandler(SecurityException.class)
    public ResponseEntity<HttpResponse> communitySecurityException(){
        return createHttpResponse(FORBIDDEN, NOT_ENOUGH_PERMISSION);
    }

    @ExceptionHandler(LockedException.class)
    public ResponseEntity<HttpResponse> lockedException(){
        return createHttpResponse(UNAUTHORIZED,ACCOUNT_LOCKED);
    }

    @ExceptionHandler(TokenExpiredException.class)
    public ResponseEntity<HttpResponse> tokenExpiredException(){
        return createHttpResponse(BAD_REQUEST, TOKEN_EXPIRED);
    }

    @ExceptionHandler(TokenNotFoundException.class)
    public ResponseEntity<HttpResponse> tokenNotFoundException(){
        return createHttpResponse(BAD_REQUEST, TOKEN_NOT_FOUND);
    }

    @ExceptionHandler(SMSNotFoundException.class)
    public ResponseEntity<HttpResponse> smsNotFoundException(){
        return createHttpResponse(BAD_REQUEST, SMS_FAIL);
    }

    @ExceptionHandler(SMSAlreadyConfirmedException.class)
    public ResponseEntity<HttpResponse> smsAlreadyConfirmedException(){
        return createHttpResponse(BAD_REQUEST, SMS_ALREADY_CONFIRMED);
    }

    @ExceptionHandler(SMSExpiredException.class)
    public ResponseEntity<HttpResponse> smsExpiredException(){
        return createHttpResponse(BAD_REQUEST, SMS_EXPIRED);
    }

    @ExceptionHandler(EmailNotVerifiedException.class)
    public ResponseEntity<HttpResponse> emailNotVerified(){
        return createHttpResponse(UNAUTHORIZED, TOKEN_NOT_VERIFIED);
    }

    @ExceptionHandler(AlreadyConfirmedTokenException.class)
    public ResponseEntity<HttpResponse> tokenNotFound(){
        return createHttpResponse(BAD_REQUEST,TOKEN_ALREADY_CONFIRMED);
    }

    @ExceptionHandler(EmailExistException.class)
    public ResponseEntity<HttpResponse> emailExistException(){
        return createHttpResponse(BAD_REQUEST, EMAIL_ALREADY_EXIST);
    }

    @ExceptionHandler(UsernameExistException.class)
    public ResponseEntity<HttpResponse> usernameExistException(){
        return createHttpResponse(BAD_REQUEST, USERNAME_ALREADY_EXIST);
    }
    @ExceptionHandler(PhoneExistException.class)
    public ResponseEntity<HttpResponse> phoneExistException(){
        return createHttpResponse(BAD_REQUEST, PHONE_ALREADY_REGISTRED);
    }

    @ExceptionHandler(EmailNotFoundException.class)
    public ResponseEntity<HttpResponse> emailNotFoundException(){
        return createHttpResponse(BAD_REQUEST, NO_USER_FOUND_BY_EMAIL);
    }
    @ExceptionHandler(PhoneNotFoundException.class)
    public ResponseEntity<HttpResponse> phoneNotFoundException(){
        return createHttpResponse(BAD_REQUEST, NO_USER_FOUND_BY_PHONE);
    }

    @ExceptionHandler(UserNotFoundException.class)
    public ResponseEntity<HttpResponse> userNotFoundException(){
        return createHttpResponse(BAD_REQUEST, NO_USER_FOUND_BY_USERNAME);
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<HttpResponse> noHandlerFoundException(NoHandlerFoundException exception){
        return createHttpResponse(BAD_REQUEST, exception.getMessage());
    }

    /**
     * A path that does not exist (bots probing /swagger-ui/, /.env, ...): plain 404,
     * not logged as an error and kept out of the daily error digest.
     */
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<HttpResponse> noResourceFoundException(org.springframework.web.servlet.resource.NoResourceFoundException exception){
        return createHttpResponse(NOT_FOUND, "Página não encontrada");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<HttpResponse> methodNotSupportedException(HttpRequestMethodNotSupportedException exception){
        HttpMethod supportedMethod = Objects.requireNonNull(exception.getSupportedHttpMethods()).iterator().next();
        return createHttpResponse(METHOD_NOT_ALLOWED, String.format(METHOD_IS_NOT_ALLOWED, supportedMethod));
    }

    // Preserve deliberate HTTP statuses from security guards and rate limiters.
    // Otherwise the catch-all Exception handler turns 403/429 into HTTP 500.
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<HttpResponse> responseStatusException(ResponseStatusException exception) {
        HttpStatus status = HttpStatus.resolve(exception.getStatusCode().value());
        if (status == null) {
            return createHttpResponse(INTERNAL_SERVER_ERROR, INTERNAL_SERVER_ERROR_MSG);
        }
        String message = exception.getReason();
        return createHttpResponse(status,
                message == null || message.isBlank() ? status.getReasonPhrase() : message);
    }

    /**
     * Services report invalid input with IllegalArgumentException and a broken
     * rule ("Já existe uma época ativa…") with IllegalStateException. Show the
     * person that reason (400/409) instead of a generic HTTP 500; technical
     * messages are never exposed.
     */
    static final String INVALID_REQUEST_DATA = "Faltam dados ou há dados inválidos no pedido.";

    /** Missing or malformed JSON (e.g. a required true/false left out): the caller's mistake, not ours. */
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<HttpResponse> unreadableBody() {
        return createHttpResponse(BAD_REQUEST, INVALID_REQUEST_DATA);
    }

    /** @Valid failures: show the rule's own Portuguese message when it is one, never field internals. */
    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
    public ResponseEntity<HttpResponse> invalidBody(org.springframework.web.bind.MethodArgumentNotValidException exception) {
        return createHttpResponse(BAD_REQUEST, validationMessage(exception.getBindingResult().getAllErrors().stream()
                .map(org.springframework.context.support.DefaultMessageSourceResolvable::getDefaultMessage).toList()));
    }

    static String validationMessage(java.util.List<String> messages) {
        for (String m : messages) {
            String shown = userFacing(m, null);
            // Bean Validation defaults are English ("must not be null"): only our Portuguese rules are shown.
            if (shown != null && !shown.matches("(?i).*\\b(must|should|size|null|blank|empty|greater|less)\\b.*")) return shown;
        }
        return INVALID_REQUEST_DATA;
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<HttpResponse> illegalArgument(IllegalArgumentException exception) {
        log.warn("Rejected request: {}", exception.toString());
        return createHttpResponse(BAD_REQUEST, userFacing(exception.getMessage(), "Pedido inválido"));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<HttpResponse> illegalState(IllegalStateException exception) {
        log.warn("Conflicting request: {}", exception.toString());
        return createHttpResponse(HttpStatus.CONFLICT,
                userFacing(exception.getMessage(), "Não foi possível concluir esta ação"));
    }

    @ExceptionHandler(SessionNotFound.class)
    public ResponseEntity<HttpResponse> sessionNotFound(SessionNotFound exception) {
        return createHttpResponse(HttpStatus.NOT_FOUND, "Sessão não encontrada");
    }

    /** The browser/app closed the connection: nothing to answer and nothing to fix. */
    @ExceptionHandler({org.springframework.web.context.request.async.AsyncRequestNotUsableException.class,
            org.apache.catalina.connector.ClientAbortException.class})
    public void clientGone(Exception exception) {
        log.debug("Client closed the connection: {}", exception.toString());
    }

    /** A message written for people: a sentence, no class names, stack details or ids. */
    static String userFacing(String message, String fallback) {
        if (message == null) return fallback;
        String text = message.strip();
        if (text.length() < 4 || text.length() > 240 || !text.contains(" ")) return fallback;
        if (text.matches("(?s).*(Exception|\\.java|\\bnull\\b|could not|Could not|SQL|JDBC|org\\.|java\\.|com\\.|\\[|\\{).*"))
            return fallback;
        return text;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.clienterror.ErrorLogService errorLog;

    @ExceptionHandler(Exception.class)
    public ResponseEntity<HttpResponse> internalServerErrorException(Exception exception, jakarta.servlet.http.HttpServletRequest request){
        log.error("Unhandled request exception", exception);
        if (errorLog != null) errorLog.recordServer(exception, request == null ? null : request.getRequestURI());
        return createHttpResponse(INTERNAL_SERVER_ERROR, INTERNAL_SERVER_ERROR_MSG);
    }

    @ExceptionHandler(NoResultException.class)
    public ResponseEntity<HttpResponse> notFoundException(NoResultException exception){
        log.error(exception.getMessage());
        return createHttpResponse(INTERNAL_SERVER_ERROR, NULL_RESULTS);
    }

    @ExceptionHandler(IOException.class)
    public ResponseEntity<HttpResponse> iOException(IOException exception){
        log.error(exception.getMessage());
        return createHttpResponse(NOT_FOUND, ERROR_PROCESSING_FILE);
    }

    private ResponseEntity<HttpResponse> createHttpResponse(HttpStatus httpStatus,String message){
        return new ResponseEntity<> (new HttpResponse(httpStatus.value(),httpStatus,httpStatus.getReasonPhrase().toUpperCase(),message),httpStatus);
    }

    @RequestMapping(ERROR_PATH)
    public ResponseEntity<HttpResponse> notFound404(ChangeSetPersister.NotFoundException exception){
        return createHttpResponse(NOT_FOUND, INVALID_URL);
    }
}
