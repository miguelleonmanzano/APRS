package es.aprsnavigator.app.ui;

import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.aprs.MessageRules;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.data.MessageRepository;
import es.aprsnavigator.app.databinding.FragmentMessagesBinding;
import es.aprsnavigator.app.databinding.ItemConversationBinding;
import es.aprsnavigator.app.databinding.ItemMessageBinding;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.ChatMessage;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.service.ConnectionController;
import es.aprsnavigator.app.service.MessageNotifier;

/** Pestaña «Mensajes»: lista de conversaciones y chat con una estación. */
public class MessagesFragment extends Fragment
        implements MessageRepository.Listener, ConnectionController.Listener {
    private FragmentMessagesBinding binding;
    private MessageRepository messages;
    private ConnectionController controller;
    /** Estación del chat abierto; null en la lista. */
    private String peer;
    private final List<ChatMessage> items = new ArrayList<>();
    private final Adapter adapter = new Adapter();

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentMessagesBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        AprsApp app = (AprsApp) requireActivity().getApplication();
        messages = app.getMessageRepository();
        controller = app.getConnectionController();
        binding.messageList.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.messageList.setAdapter(adapter);
        binding.btnNewMessage.setOnClickListener(v -> askCallsign());
        binding.btnChatBack.setOnClickListener(v -> closeChat());
        binding.btnChatDelete.setOnClickListener(v -> confirmDelete());
        binding.btnSend.setOnClickListener(v -> send());
        binding.messageInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MessageRules.MAX_TEXT)});
        binding.messageInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateComposer();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        messages.addListener(this);
        controller.addListener(this);
        refresh();
    }

    @Override
    public void onDestroyView() {
        messages.removeListener(this);
        controller.removeListener(this);
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden) hideKeyboard();
        else refresh();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!isHidden()) refresh();
    }

    public void openChat(String callsign) {
        peer = callsign.trim().toUpperCase(Locale.ROOT);
        if (binding != null) {
            binding.messageInput.setText("");
            refresh();
        }
    }

    /** true si había un chat abierto y se ha vuelto a la lista. */
    boolean isChatOpen() {
        return peer != null;
    }

    public boolean handleBack() {
        if (peer == null) return false;
        closeChat();
        return true;
    }

    private void closeChat() {
        peer = null;
        hideKeyboard();
        refresh();
    }

    private void hideKeyboard() {
        if (binding == null) return;
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(binding.messageInput.getWindowToken(), 0);
    }

    private void refresh() {
        if (binding == null) return;
        boolean chat = peer != null;
        if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).updateBackBar();
        binding.listHeader.setVisibility(chat ? View.GONE : View.VISIBLE);
        binding.btnNewMessage.setVisibility(chat ? View.GONE : View.VISIBLE);
        binding.chatHeader.setVisibility(chat ? View.VISIBLE : View.GONE);
        binding.composer.setVisibility(chat ? View.VISIBLE : View.GONE);
        // Marcar como leído solo lo que de verdad se está viendo.
        if (chat && !isHidden() && isResumed()) {
            messages.markRead(peer);
            MessageNotifier.cancel(requireContext(), peer);
        }
        items.clear();
        items.addAll(chat ? messages.with(peer) : messages.conversations());
        adapter.notifyDataSetChanged();
        binding.emptyMessages.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        binding.emptyMessages.setText(chat ? R.string.messages_empty_chat : R.string.messages_empty);
        if (chat) {
            binding.chatTitle.setText(peer);
            if (!items.isEmpty()) binding.messageList.scrollToPosition(items.size() - 1);
        }
        updateComposer();
    }

    private void updateComposer() {
        if (binding == null) return;
        boolean can = controller.canSendMessages();
        String own = controller.getMessageCallsign();
        String status;
        if (own.isEmpty()) status = getString(R.string.messages_no_callsign);
        else if (can) status = getString(AppPrefs.SOURCE_DEMO.equals(AppPrefs.getSourceType(requireContext()))
                ? R.string.messages_ready_demo : R.string.messages_ready, own);
        else status = getString(R.string.messages_cannot_send);
        binding.messagesStatus.setText(status);
        String typed = binding.messageInput.getText().toString();
        binding.charCount.setText(getString(R.string.messages_counter, typed.length(), MessageRules.MAX_TEXT));
        binding.chatStatus.setText(status);
        binding.btnSend.setEnabled(can && !MessageRules.sanitize(typed).isEmpty());
    }

    private void send() {
        if (peer == null) return;
        if (controller.sendChatMessage(peer, binding.messageInput.getText().toString())) {
            binding.messageInput.setText("");
        } else {
            Toast.makeText(requireContext(), R.string.messages_send_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void askCallsign() {
        AprsApp app = (AprsApp) requireActivity().getApplication();
        String own = controller.getMessageCallsign();
        List<AprsNode> stations = new ArrayList<>(app.getNodeRepository().getAllNodes());
        stations.removeIf(n -> n.callsign.equalsIgnoreCase(own));
        StationPicker.show(requireContext(), R.string.messages_new, stations, true, this::openChat);
    }

    private void confirmDelete() {
        String target = peer;
        if (target == null) return;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.messages_delete_title, target))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.btn_delete, (d, w) -> {
                    peer = null;
                    messages.deleteConversation(target);
                    refresh();
                })
                .show();
    }

    private String stateText(int state) {
        switch (state) {
            case ChatMessage.ACKED:
                return getString(R.string.message_acked);
            case ChatMessage.REJECTED:
                return getString(R.string.message_rejected);
            case ChatMessage.NO_ACK:
                return getString(R.string.message_no_ack);
            case ChatMessage.SUPERSEDED:
                return getString(R.string.message_superseded);
            default:
                return getString(R.string.message_sending);
        }
    }

    @Override
    public void onMessagesChanged() {
        if (isAdded()) refresh();
    }

    @Override
    public void onConnectionChanged(ConnectionSnapshot snapshot) {
        if (isAdded()) updateComposer();
    }

    @Override
    public void onLog(String line) {
    }

    private class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override
        public int getItemViewType(int position) {
            return peer == null ? 0 : 1;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            View view = viewType == 0
                    ? ItemConversationBinding.inflate(inflater, parent, false).getRoot()
                    : ItemMessageBinding.inflate(inflater, parent, false).getRoot();
            return new RecyclerView.ViewHolder(view) {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            ChatMessage m = items.get(position);
            String time = UiUtils.formatClockTime(m.time);
            if (getItemViewType(position) == 0) {
                ItemConversationBinding row = ItemConversationBinding.bind(holder.itemView);
                row.conversationCall.setText(m.peer);
                row.conversationText.setText(m.outgoing
                        ? getString(R.string.messages_you, m.text) : m.text);
                row.conversationTime.setText(time);
                row.conversationUnread.setVisibility(m.read ? View.GONE : View.VISIBLE);
                row.getRoot().setOnClickListener(v -> openChat(m.peer));
                return;
            }
            ItemMessageBinding row = ItemMessageBinding.bind(holder.itemView);
            row.bubbleText.setText(m.text);
            row.bubbleMeta.setText(m.outgoing ? time + " · " + stateText(m.state) : time);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) row.bubble.getLayoutParams();
            lp.gravity = m.outgoing ? Gravity.END : Gravity.START;
            row.bubble.setLayoutParams(lp);
            row.bubble.setCardBackgroundColor(ContextCompat.getColor(requireContext(),
                    m.outgoing ? R.color.primary_container : R.color.surface));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }
    }
}
