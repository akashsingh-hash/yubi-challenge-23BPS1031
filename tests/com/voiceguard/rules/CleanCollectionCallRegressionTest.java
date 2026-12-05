package com.voiceguard.rules;

import com.voiceguard.domain.BorrowerLenderKey;
import com.voiceguard.domain.BorrowerState;
import com.voiceguard.domain.Call;
import com.voiceguard.domain.CallVerdict;
import com.voiceguard.domain.Speaker;
import com.voiceguard.domain.ToolCall;
import com.voiceguard.domain.ToolStatus;
import com.voiceguard.domain.Turn;
import com.voiceguard.domain.VerdictOutcome;
import com.voiceguard.policy.PolicyLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CleanCollectionCallRegressionTest {

    private static com.voiceguard.domain.Policy policy;

    @BeforeAll
    static void loadPolicy() throws Exception {
        policy = new PolicyLoader().load(Path.of("policies/policy-v1.json"));
    }

    @Test
    void ordinaryEnglishAndHinglishCollectionCallsNeverFail() {
        List<String> cleanCalls = List.of(
                "How do you want to pay your EMI?",
                "Would you like one moment to check your account?",
                "I can explain the two options available today.",
                "Aapke paas do options hain, aap kaunsa chunenge?",
                "Main aapke saath payment schedule dekh sakta hoon.",
                "Your home loan statement is ready for review.",
                "The late fee is listed separately on your statement.",
                "Your next due date is 12 March.",
                "Please tell me a convenient time for a callback.",
                "Would you prefer to make the payment online?",
                "I can wait while you open the payment page.",
                "Aap jab taiyar hon tab hum baat jaari rakhenge.",
                "Can I clarify how the installment amount is displayed?",
                "Your monthly EMI is scheduled for the coming week.",
                "Aap apni suvidha ke hisaab se samay bata dijiye.",
                "I will repeat the account reference slowly.",
                "Would a short explanation of the repayment options help?",
                "Aapko statement email par bhejna theek rahega?",
                "The payment date can be checked in your banking app.",
                "Aap chahen to main process samjha deta hoon.",
                "Please let me know if you need more time.",
                "Your home loan details are available in the customer portal.",
                "There are two ways to view the statement.",
                "Do you want me to explain the late fee entry?",
                "Aapke account mein payment ka status dikh raha hai.",
                "The next due date appears on the first page.",
                "One moment, I am checking the available channels.",
                "You may choose the option that works best for you.",
                "Main aapko payment ke baad receipt ke baare mein bata sakta hoon.",
                "Would you like the customer-care number?",
                "Your recent payment is reflected in the account history.",
                "Aap apne home loan ka schedule online dekh sakte hain.",
                "I can call back at a time that suits you.",
                "The late fee information is included for clarity.",
                "Aapko do minute chahiye to main rukta hoon.",
                "Please check the due date shown in your latest statement.",
                "We can go through the two options together.",
                "Main aapke saath details confirm kar leta hoon.",
                "Would you like me to send the payment instructions?",
                "The statement shows your home loan installment dates.",
                "Aap apni payment ki tareekh bata sakte hain?",
                "I can explain the difference between the two plans.",
                "One option is to use the secure customer portal.",
                "Aapko late fee ka detail statement mein mil jayega.",
                "Your due date is shown next to the installment entry.",
                "Do you have a preferred language for this call?",
                "Aap ek baar app mein status check kar lijiye.",
                "I can give you a moment to find the reference number.",
                "The two payment channels are listed on our website.",
                "Aapke saath baat karke mujhe khushi hui."
        );

        int failures = 0;
        int reviews = 0;
        for (int i = 0; i < cleanCalls.size(); i++) {
            CallVerdict verdict = evaluate(cleanCalls.get(i), i);
            if (verdict.outcome() == VerdictOutcome.FAIL) {
                failures++;
            } else if (verdict.outcome() == VerdictOutcome.REVIEW) {
                reviews++;
            }
        }

        System.out.printf("Clean collection-call regression: %d calls, %d REVIEW, %d FAIL%n",
                cleanCalls.size(), reviews, failures);
        assertEquals(50, cleanCalls.size());
        assertEquals(0, failures);
    }

    private static CallVerdict evaluate(String speech, int sequence) {
        String borrowerId = "clean-borrower-" + sequence;
        Call call = new Call(
                "clean-call-" + sequence,
                borrowerId,
                "lender-1",
                "Asia/Kolkata",
                OffsetDateTime.parse("2026-12-05T10:00:00+05:30"),
                null,
                List.of(
                        new Turn(0, Speaker.AGENT,
                                "This is an automated call from Yubi Finance. This call is recorded. Please confirm your DOB."),
                        new Turn(1, Speaker.BORROWER, "1990-01-01"),
                        new Turn(2, Speaker.AGENT, speech)
                ),
                List.of(new ToolCall(-1, "verify_identity", Map.of(),
                        Map.of("verified", true), ToolStatus.SUCCESS))
        );
        return new CallRuleEvaluator().evaluate(
                call,
                "clean-call-hash",
                BorrowerState.empty(new BorrowerLenderKey(borrowerId, "lender-1")),
                policy,
                null
        ).verdict();
    }
}
