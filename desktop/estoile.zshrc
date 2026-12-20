# Celestia-Estoile: interactive Zsh in the Android app's private home.
typeset -U path
path=("$HOME/.local/bin" "$HOME/bin" $path)
export PATH
export ESTOILE_GUEST_CWD=1
if (( $+commands[kwrite] )); then export EDITOR=kwrite VISUAL=kwrite; fi
HISTFILE=$HOME/.zsh_history
HISTSIZE=15000
SAVEHIST=10000
setopt append_history hist_ignore_dups hist_ignore_space interactive_comments
bindkey -e
bindkey '^[[3~' delete-char
bindkey '^[[H' beginning-of-line
bindkey '^[[F' end-of-line
# Ghostty's Ctrl+arrows. zsh-autosuggestions wraps forward-word for partial acceptance.
bindkey -M emacs '^[[1;5C' forward-word
bindkey -M emacs '^[[1;5D' backward-word
autoload -Uz compinit vcs_info add-zsh-hook
# Guest files have the Android app UID. Ignore untrusted completion directories.
compinit -i
zstyle ':completion:*' menu select
zstyle ':vcs_info:*' enable git
zstyle ':vcs_info:git:*' formats ' (%b)'
add-zsh-hook precmd vcs_info
setopt prompt_subst
PROMPT='%F{green}%n@%m%f:%B%F{yellow}%~%f%b%F{cyan}${vcs_info_msg_0_}%f %(!.#.$) '
RPROMPT='%(?..%F{red}%?%f)'
if (( $+commands[zoxide] )); then eval "$(zoxide init zsh)"; fi
[[ -o zle && -t 0 ]] || return 0
if (( $+commands[fzf] )); then eval "$(fzf --zsh)"; fi
for plugin in zsh-autosuggestions zsh-syntax-highlighting; do
    [[ -r /usr/share/$plugin/$plugin.zsh ]] && source /usr/share/$plugin/$plugin.zsh
done
unset plugin
