package com.example.desporto24.controllers;

import com.example.desporto24.service.SessionGuestRequestService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

/** Guest requests are not bookings until the real organizer explicitly approves. */
@RestController
@RequestMapping("/api/sessions/{sessionId}")
@RequiredArgsConstructor
public class SessionGuestRequestController {
    private final SessionGuestRequestService guests;
    private final com.example.desporto24.service.interfaces.SessionService sessionService;

    /** Malformed guest POST bodies are client errors, not backend exceptions. */
    private static <T> T required(T value) {
        if (value == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pedido inválido");
        return value;
    }

    @PostMapping("/guest-join-account")
    public com.example.desporto24.model.dto.session.JoinSessionResponse joinWithAccount(
            @PathVariable Long sessionId, @RequestBody Map<String,String> body, Authentication auth) {
        return sessionService.joinWithGuestToken(
                sessionId, body == null ? null : body.get("token"), auth.getName());
    }

    /** Signed invitation + authenticated account: report the real participation state. */
    @PostMapping("/guest-member-presence")
    public SessionGuestRequestService.MemberPresence memberPresence(
            @PathVariable Long sessionId,@RequestBody Map<String,String> body,Authentication auth) {
        return guests.memberPresence(sessionId,body==null?null:body.get("token"),
                auth==null?null:auth.getName());
    }

    @PostMapping("/guest-link")
    public Map<String,String> createLink(@PathVariable Long sessionId,Authentication auth){
        return Map.of("token",guests.issueLink(sessionId,auth.getName()));
    }
    /** Organiser only: the invitation link already in use (created the first time). */
    @GetMapping("/guest-link")
    public SessionGuestRequestService.CurrentGuestLink currentGuestLink(
            @PathVariable Long sessionId, Authentication auth) {
        return guests.currentLink(sessionId,auth==null?null:auth.getName());
    }

    /** «Só jogadores com conta»: anyone signed in may read it; only the organiser changes it. */
    @GetMapping("/accounts-only")
    public SessionGuestRequestService.AccountsOnly accountsOnly(@PathVariable Long sessionId, Authentication auth) {
        return guests.accountsOnly(sessionId,auth==null?null:auth.getName());
    }
    @PutMapping("/accounts-only")
    public SessionGuestRequestService.AccountsOnly setAccountsOnly(
            @PathVariable Long sessionId,@RequestBody Map<String,Boolean> body,Authentication auth) {
        return guests.setAccountsOnly(sessionId,auth==null?null:auth.getName(),
                Boolean.TRUE.equals(body==null?null:body.get("accountsOnly")));
    }

    @PostMapping("/guest-preview")
    public com.example.desporto24.model.dto.session.SessionPublicPreviewResponse preview(
            @PathVariable Long sessionId,@RequestBody Map<String,String> body){
        return guests.preview(sessionId,required(body).get("token"));
    }
    @PostMapping("/guest-roster")
    public SessionGuestRequestService.GuestRoster roster(
            @PathVariable Long sessionId,@RequestBody Map<String,String> body){
        return guests.roster(sessionId,required(body).get("token"));
    }
    /** Who is waiting for a place (organiser, participants and people waiting). */
    @GetMapping("/waitlist")
    public List<SessionGuestRequestService.WaitlistEntry> waitlist(
            @PathVariable Long sessionId, Authentication auth) {
        return guests.waitlist(sessionId,auth==null?null:auth.getName());
    }
    /** Participant display roster only, never the organizer's guest administration DTO. */
    @GetMapping("/guest-confirmed-guests")
    public List<SessionGuestRequestService.ConfirmedGuest> confirmedGuestsForParticipant(
            @PathVariable Long sessionId, Authentication auth) {
        return guests.confirmedGuestsForMember(sessionId,auth==null?null:auth.getName());
    }

    /** Invitation bearer only; never exposed by the anonymous public preview. */
    @PostMapping("/guest-confirmed-players")
    public List<SessionGuestRequestService.ConfirmedPlayer> confirmedPlayers(
            @PathVariable Long sessionId,@RequestBody Map<String,String> body){
        return guests.confirmedPlayers(sessionId,body==null?null:body.get("token"));
    }

    @PostMapping("/guest-requests")
    public SessionGuestRequestService.GuestReceipt request(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.GuestRequestInput body){
        return guests.request(sessionId,body);
    }
    /** Confirmed guest (private receipt, no account): Stripe's payment page for their place. */
    @PostMapping("/guest-requests/checkout")
    public com.example.desporto24.service.payment.OnlinePaymentService.Link guestCheckout(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.GuestCheckoutInput body){
        return guests.guestCheckout(sessionId,body);
    }

    /** Back on the invitation link after the game, on another phone: guests who still have to pay. */
    @PostMapping("/guest-requests/unpaid")
    public java.util.List<SessionGuestRequestService.UnpaidGuest> unpaidGuests(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.InviteInput body){
        return guests.unpaidGuestsByInvite(sessionId,body);
    }
    @PostMapping("/guest-requests/pay-by-invite")
    public SessionGuestRequestService.PayTokenView payByInvite(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.InviteInput body){
        return guests.payTokenByInvite(sessionId,body);
    }
    /** Personal payment link the organiser sent to a guest (no account): how to pay, on any phone. */
    @PostMapping("/guest-requests/pay-link")
    public SessionGuestRequestService.PayLinkPayment payLink(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.PayLinkInput body){
        return guests.paymentByLink(sessionId,body);
    }
    @PostMapping("/guest-requests/pay-link/checkout")
    public com.example.desporto24.service.payment.OnlinePaymentService.Link payLinkCheckout(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.PayLinkInput body){
        return guests.checkoutByLink(sessionId,body);
    }

    @PostMapping("/guest-requests/payment")
    public SessionGuestRequestService.GuestPayment payment(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.ReceiptInput body){
        return guests.payment(sessionId,body);
    }
    @PostMapping("/guest-requests/history")
    public SessionGuestRequestService.GuestHistory history(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.ReceiptInput body){
        return guests.history(sessionId,body);
    }
    @PostMapping("/guest-requests/status")
    public SessionGuestRequestService.GuestReceipt status(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.ReceiptInput body){
        return guests.status(sessionId,body);
    }
    /** Change only the confirmed player authenticated by the private receipt. */
    @PostMapping("/guest-requests/change-player")
    public SessionGuestRequestService.GuestReceipt changePlayer(
            @PathVariable Long sessionId,
            @RequestBody SessionGuestRequestService.ChangeGuestIdentityInput body){
        return guests.changeGuestIdentity(sessionId,body);
    }

    /** Receipt proves ownership; the shared invitation does not. */
    @PostMapping("/guest-requests/cancel-self")
    public SessionGuestRequestService.GuestReceipt cancelSelf(
            @PathVariable Long sessionId,@RequestBody SessionGuestRequestService.ReceiptInput body){
        return guests.cancelByReceipt(sessionId,body);
    }

    @PostMapping("/guest-requests/link-account")
    public SessionGuestRequestService.LinkedReceipt linkAccount(
            @PathVariable Long sessionId,@RequestBody SessionGuestRequestService.ReceiptInput body,
            Authentication auth){
        return guests.linkAccount(sessionId,body,auth.getName());
    }

    @PostMapping("/guest-requests/{requestId}/cancel")
    public SessionGuestRequestService.GuestView cancel(
            @PathVariable Long sessionId,@PathVariable Long requestId,Authentication auth){
        return guests.cancel(sessionId,requestId,auth.getName());
    }

    @GetMapping("/guest-requests")
    public List<SessionGuestRequestService.GuestView> list(
            @PathVariable Long sessionId,Authentication auth){
        return guests.list(sessionId,auth.getName());
    }
    @PostMapping("/guest-requests/{requestId}/decision")
    public SessionGuestRequestService.GuestView review(
            @PathVariable Long sessionId,@PathVariable Long requestId,
            @RequestBody Map<String,Boolean> body,Authentication auth){
        Map<String, Boolean> decision = required(body);
        if (!decision.containsKey("approve") || decision.get("approve") == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Decisão obrigatória");
        return guests.review(sessionId,requestId,decision.get("approve"),auth.getName());
    }
}
